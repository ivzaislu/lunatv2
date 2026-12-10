package app.lunatv.player.data.artwork

import android.util.AtomicFile
import app.lunatv.core.ArtworkPolicy
import java.io.*
import java.util.zip.CRC32

/** Private, disposable compressed raster cache. The only persisted identity is a
 * SHA-256 digest; no URL, headers, cookies or provider response metadata.
 * Live picons only. VOD artwork is RAM-only; legacy VOD files are retired on IO. */
internal class ArtworkDiskCache(private val directory: File,
                                private val logoLimit: Long = 32L * 1024 * 1024,
                                private val clock: () -> Long = System::currentTimeMillis) {
    class Hit(val bytes: ByteArray, val remainingMs: Long)
    data class Usage(val bytes: Long, val maxBytes: Long)
    private data class Entry(val length: Long, val used: Long)
    private class Partition(val directory: File, val limit: Long, val maxEntries: Int) {
        var initialized = false
        var bytes = 0L
        val entries = LinkedHashMap<String, Entry>(64, .75f, true)
    }
    private val logos = Partition(File(directory, "live"), logoLimit, 4096)
    private fun validKey(key: String) = key.length == 64 && key.all { it in '0'..'9' || it in 'a'..'f' }
    private fun path(p: Partition, key: String) = File(p.directory, "$key.img")

    private fun initialize(p: Partition) {
        if (p.initialized) return
        p.directory.mkdirs()
        p.directory.listFiles()?.filter { it.name.endsWith(".img.new") }?.forEach { pending ->
            val key = pending.name.removeSuffix(".img.new")
            if (validKey(key)) pending.delete()
        }
        p.directory.listFiles()?.filter { it.name.endsWith(".img.bak") }?.forEach { backup ->
            // Recover only known cache files; AtomicFile handles an interrupted replacement.
            val key = backup.name.removeSuffix(".img.bak")
            if (validKey(key)) runCatching { AtomicFile(path(p, key)).openRead().close() }
        }
        p.directory.listFiles()?.filter { it.name.endsWith(".img") && validKey(it.name.removeSuffix(".img")) }
            ?.sortedBy { it.lastModified() }?.forEach { file ->
                val key = file.name.removeSuffix(".img")
                val size = file.length()
                if (size in (HEADER_BYTES + 1)..(HEADER_BYTES + ArtworkPolicy.MAX_BYTES)) {
                    p.entries.put(key, Entry(size, file.lastModified()))?.let { p.bytes -= it.length }
                    p.bytes += size
                } else AtomicFile(file).delete()
            }
        p.initialized = true
        prune(p)
    }

    private fun remove(p: Partition, key: String) {
        p.entries.remove(key)?.let { p.bytes -= it.length }
        AtomicFile(path(p, key)).delete()
    }
    private fun prune(p: Partition) {
        while (p.bytes > p.limit || p.entries.size > p.maxEntries) remove(p, p.entries.keys.first())
    }

    fun usage(): Usage {
        return synchronized(logos) {
            try { initialize(logos) } catch (_: Exception) { /* disposable cache */ }
            Usage(logos.bytes, logoLimit)
        }
    }

    /** Retire only known legacy files, including interrupted AtomicFile writes.
     * The old hashed VOD partition did not encode artwork type. */
    fun clearLegacyVod() {
        val legacy = File(directory, "vod")
        if (!legacy.isDirectory) return
        legacy.listFiles()?.forEach { file ->
            val key = file.name.removeSuffix(".new").removeSuffix(".bak").removeSuffix(".img")
            if (validKey(key) && file.name in listOf("$key.img", "$key.img.new", "$key.img.bak") && file.isFile)
                file.delete()
        }
        legacy.delete()
    }

    fun read(key: String, live: Boolean): Hit? {
        require(validKey(key))
        if (!live) return null
        val p = logos
        return synchronized(p) { try {
            // A cold hit needs only this file, not a scan of thousands of cached images.
            val file = path(p, key)
            if (!file.exists() && !File(file.path + ".bak").exists()) {
                p.entries.remove(key)?.let { p.bytes -= it.length }
                return null
            }
            val hit = AtomicFile(file).openRead().use { raw ->
                val size = raw.channel.size()
                require(size in (HEADER_BYTES + 1)..(HEADER_BYTES + ArtworkPolicy.MAX_BYTES))
                DataInputStream(BufferedInputStream(raw)).use { input ->
                    require(input.readInt() == VERSION)
                    val created = input.readLong()
                    val ttl = input.readLong()
                    val age = clock() - created
                    require(ttl in 1L..MAX_TTL && age in 0L until ttl)
                    val count = input.readInt()
                    require(count in 1..ArtworkPolicy.MAX_BYTES && size == HEADER_BYTES + count)
                    val expected = input.readLong()
                    val bytes = ByteArray(count)
                    input.readFully(bytes)
                    require(input.read() == -1 && CRC32().apply { update(bytes) }.value == expected)
                    Hit(bytes, ttl - age)
                }
            }
            // Touch at most once per minute: keep LRU without writing metadata
            // for every render. Creation time and expiration are immutable.
            val now = clock()
            val old = p.entries[key]
            if (now - (old?.used ?: file.lastModified()) >= 60_000L) {
                file.setLastModified(now)
                if (old != null) p.entries[key] = old.copy(used = now)
            }
            hit
        } catch (_: Exception) { remove(p, key); null } }
    }

    fun write(key: String, live: Boolean, bytes: ByteArray, ttlMs: Long) {
        require(validKey(key))
        if (!live) return
        val p = logos
        if (bytes.size !in 1..ArtworkPolicy.MAX_BYTES || ttlMs <= 0 ||
            HEADER_BYTES + bytes.size > p.limit) return
        synchronized(p) {
        val file = path(p, key)
        val atomic = AtomicFile(file)
        var raw: FileOutputStream? = null
        try {
            initialize(p)
            val stream = atomic.startWrite()
            raw = stream
            val out = DataOutputStream(BufferedOutputStream(stream))
            out.writeInt(VERSION)
            out.writeLong(clock())
            out.writeLong(ttlMs.coerceAtMost(MAX_TTL))
            out.writeInt(bytes.size)
            out.writeLong(CRC32().apply { update(bytes) }.value)
            out.write(bytes)
            out.flush()
            atomic.finishWrite(stream)
            raw = null
            val now = clock()
            file.setLastModified(now)
            p.entries.remove(key)?.let { p.bytes -= it.length }
            p.entries[key] = Entry(file.length(), now)
            p.bytes += file.length()
            prune(p)
        } catch (_: Exception) { raw?.let(atomic::failWrite) }
        }
    }

    fun discard(key: String, live: Boolean) {
        require(validKey(key))
        if (!live) return
        val p = logos
        synchronized(p) { remove(p, key) }
    }
    companion object {
        private const val VERSION = 1
        private const val HEADER_BYTES = 32L
        const val MAX_TTL = 24L * 60 * 60 * 1000
    }
}
