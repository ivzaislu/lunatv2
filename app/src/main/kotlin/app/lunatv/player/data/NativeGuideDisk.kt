package app.lunatv.player.data

import android.util.AtomicFile
import app.lunatv.core.PlaylistIdentity
import app.lunatv.core.PlaylistRef
import app.lunatv.core.StalkerApi
import java.io.*

/** Recent native EPG for visited channels only. Raw times survive shift changes.
 * No URLs, auth headers or provider session data; the cache may be evicted at any time.
 * Call on IO. Generation-specific filenames prevent reuse after source edits.
 */
internal class NativeGuideDisk(private val directory: File, private val now: () -> Long = System::currentTimeMillis) {
    private fun prefix(source: String) = PlaylistIdentity.digest("native.epg.source.v1", source)
    private fun path(ref: PlaylistRef, channel: String) = File(directory,
        prefix(ref.sourceId) + "-" + PlaylistIdentity.digest("native.epg.channel.v1", ref.generation, channel) + ".epg")

    private data class Key(val source: String, val generation: String, val channel: String)
    private data class Parsed(val stamp: Long, val rows: List<StalkerApi.EpgEntry>?)
    // Cache parsed raw rows, not projected copies for every time window.
    private val parsed = object : android.util.LruCache<Key, Parsed>(512 * 1024) {
        override fun sizeOf(key: Key, value: Parsed): Int = 128 + 2 *
            (key.source.length + key.generation.length + key.channel.length) +
            value.rows.orEmpty().sumOf { 128 + 2 * (it.id.length + it.title.length + (it.description?.length ?: 0)) }
    }
    // Initialize the disposable disk index on the first write only.
    // Cold reads still touch just one file; subsequent writes need no directory sort.
    private val files = LinkedHashMap<File, Long>()
    private var indexedBytes = 0L
    private var indexed = false
    private fun forget(file: File) { files.remove(file)?.let { indexedBytes -= it } }
    private fun remove(file: File) {
        forget(file)
        AtomicFile(file).delete()
    }
    private fun indexFiles() {
        if (indexed) return
        files.clear()
        indexedBytes = 0L
        directory.listFiles()?.filter { it.name.endsWith(".epg") }?.sortedBy { it.lastModified() }
            ?.forEach { file -> val size = file.length(); files[file] = size; indexedBytes += size }
        indexed = true
    }
    private fun prune() {
        while (files.size > 128 || indexedBytes > 12L * 1024 * 1024) remove(files.keys.first())
    }
    private var fileReads = 0L
    @Synchronized internal fun readCount() = fileReads
    @Synchronized fun trimMemory() { parsed.evictAll() }
    private fun key(ref: PlaylistRef, channel: String) = Key(ref.sourceId, ref.generation, channel)

    @Synchronized fun read(ref: PlaylistRef, channel: String): List<StalkerApi.EpgEntry>? {
        val key = key(ref, channel)
        parsed.get(key)?.let { cached ->
            val ttl = if (cached.rows == null) 30_000L else 24L * 3600000L
            if (now() - cached.stamp in 0L until ttl) return cached.rows
            parsed.remove(key)
        }
        val file = path(ref, channel)
        val atomic = AtomicFile(file)
        if (!file.exists() && !File(file.path + ".bak").exists()) {
            forget(file)
            parsed.put(key, Parsed(now(), null))
            return null
        }
        return try {
            fileReads++
            atomic.openRead().use { raw ->
                require(raw.channel.size() in 1L..MAX_BYTES)
                DataInputStream(BufferedInputStream(raw)).use { input ->
                    require(input.readInt() == 1)
                    val stamp = input.readLong()
                    require(now() - stamp in 0L until 24L * 3600000L)
                    val count = input.readInt()
                    require(count in 1..512)
                    List(count) {
                        val id = input.readUTF()
                        val start = input.readLong()
                        val end = input.readLong()
                        val title = input.readUTF()
                        val desc = if (input.readBoolean()) input.readUTF() else null
                        require(start >= 0L && end > start)
                        StalkerApi.EpgEntry(id, start, end, title, desc, input.readBoolean())
                    }.also {
                        require(input.read() == -1)
                        parsed.put(key, Parsed(stamp, it))
                    }
                }
            }
        } catch (_: Exception) {
            remove(file)
            parsed.put(key, Parsed(now(), null))
            null
        }
    }

    @Synchronized fun write(ref: PlaylistRef, channel: String, sourceRows: List<StalkerApi.EpgEntry>, skipRecent: Boolean = false) {
        val file = path(ref, channel)
        if (skipRecent && file.exists() && now() - file.lastModified() in 0L until 600_000L) return
        val rows = sourceRows.distinctBy { Triple(it.id, it.startMs, it.endMs) }
            .filter { it.endMs > now() - 3L * 3600000L && it.startMs < now() + 24L * 3600000L }
            .sortedBy { it.startMs }
        if (rows.isEmpty() || rows.size > 512 || rows.sumOf {
                100L + 3L * (it.id.length + it.title.length + (it.description?.length ?: 0))
            } > MAX_BYTES) return
        val atomic = AtomicFile(file)
        var raw: FileOutputStream? = null
        try {
            directory.mkdirs()
            indexFiles()
            val stream = atomic.startWrite()
            raw = stream
            val out = DataOutputStream(BufferedOutputStream(stream))
            val stamp = now()
            out.writeInt(1); out.writeLong(stamp); out.writeInt(rows.size)
            for (row in rows) {
                out.writeUTF(row.id); out.writeLong(row.startMs); out.writeLong(row.endMs)
                out.writeUTF(row.title); out.writeBoolean(row.description != null)
                row.description?.let(out::writeUTF); out.writeBoolean(row.archived)
            }
            out.flush()
            require(stream.channel.size() <= MAX_BYTES)
            atomic.finishWrite(stream); raw = null
            parsed.put(key(ref, channel), Parsed(stamp, rows))
            forget(file)
            val size = file.length()
            files[file] = size
            indexedBytes += size
            prune()
        } catch (_: Exception) { raw?.let(atomic::failWrite) }
    }

    @Synchronized fun clear(source: String?) {
        if (source == null) parsed.evictAll()
        else parsed.snapshot().keys.filter { it.source == source }.forEach { parsed.remove(it) }
        val prefix = source?.let(::prefix)
        directory.listFiles()?.filter { it.name.endsWith(".epg") && (prefix == null || it.name.startsWith(prefix + "-")) }
            ?.forEach(::remove)
        if (source == null) {
            files.clear()
            indexedBytes = 0L
        } else files.keys.filter { it.name.startsWith(prefix + "-") }.forEach(::forget)
    }

    companion object { private const val MAX_BYTES = 256L * 1024 }
}
