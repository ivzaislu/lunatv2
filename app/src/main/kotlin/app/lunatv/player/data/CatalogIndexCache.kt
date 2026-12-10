package app.lunatv.player.data

import android.util.AtomicFile
import app.lunatv.core.*
import java.io.*
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Disposable navigation snapshots only (no stream URLs, credentials, headers or EPG).
 * One load at a time avoids duplicate index construction for UI, guide and LAN.
 * SQLite is authoritative; callers validate the published generation before and after.
 */
internal class CatalogIndexCache(private val directory: File?, private val ramLimit: Long = 12L * 1024 * 1024) {
    private data class Entry(val index: PlaylistIndex, val bytes: Long)
    private val lock = Mutex()
    private val ramLock = Any()
    private val entries = LinkedHashMap<Pair<String, String>, Entry>(4, .75f, true)
    private var bytes = 0L
    private val hits = java.util.concurrent.atomic.AtomicLong()
    private val diskHits = java.util.concurrent.atomic.AtomicLong()
    private val builds = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var lastMs = 0L
    data class Stats(val ramHits: Long, val diskHits: Long, val builds: Long, val lastMs: Long)
    fun stats() = Stats(hits.get(), diskHits.get(), builds.get(), lastMs)

    private fun cached(source: CatalogSource): PlaylistIndex? = synchronized(ramLock) {
        entries[source.sourceId to source.generation]?.index?.takeIf { it.count == source.entries }
    }

    suspend fun get(source: CatalogSource, build: suspend () -> PlaylistIndex): PlaylistIndex {
        val started = System.nanoTime()
        val key = source.sourceId to source.generation
        val context = currentCoroutineContext()
        context.ensureActive()
        fun hit(index: PlaylistIndex): PlaylistIndex {
            hits.incrementAndGet()
            lastMs = (System.nanoTime() - started) / 1_000_000L
            return index
        }
        // A ready RAM index must not queue behind another source's disk restore/import.
        cached(source)?.let { return hit(it) }
        return lock.withLock {
        cached(source)?.let { return@withLock hit(it) }
        val restored = read(source) { context.ensureActive() }
        val index = if (restored != null) {
            diskHits.incrementAndGet(); restored
        } else {
            builds.incrementAndGet()
            build().also { context.ensureActive(); write(it) { context.ensureActive() } }
        }
        context.ensureActive()
        val weight = index.estimatedBytes()
        // Remove older generations of this source; retain only a bounded set.
        synchronized(ramLock) {
            entries.keys.filter { it.first == source.sourceId }.forEach { old -> bytes -= entries.remove(old)!!.bytes }
            if (weight <= ramLimit) {
                entries[key] = Entry(index, weight)
                bytes += weight
            }
            while (bytes > ramLimit || entries.size > 3) {
                val oldest = entries.keys.first()
                bytes -= entries.remove(oldest)!!.bytes
            }
        }
        lastMs = (System.nanoTime() - started) / 1_000_000L
        index
        }
    }

    suspend fun trim(keep: Set<Pair<String, String>>? = null) = lock.withLock {
        synchronized(ramLock) {
            entries.keys.filter { keep == null || it !in keep }.forEach { bytes -= entries.remove(it)!!.bytes }
        }
        if (keep != null) {
            val names = keep.mapTo(HashSet<String>()) { filename(it.first) }
            directory?.listFiles()?.forEach { file ->
                if (file.name.endsWith(".idx") && file.name !in names) AtomicFile(file).delete()
            }
        }
    }

    private fun filename(id: String) = PlaylistIdentity.digest("catalog.index.file.v1", id) + ".idx"
    private fun file(id: String) = directory?.let { File(it, filename(id)) }

    private fun read(source: CatalogSource, checkActive: () -> Unit): PlaylistIndex? {
        val path = file(source.sourceId) ?: return null
        val atomic = AtomicFile(path)
        if (!path.exists() && !File(path.path + ".bak").exists()) return null
        return try {
            atomic.openRead().use { raw ->
                require(raw.channel.size() in 1L..MAX_FILE)
                val crc = CRC32()
                DataInputStream(CheckedInputStream(BufferedInputStream(raw), crc)).use { input ->
                    require(input.readInt() == MAGIC && input.readInt() == VERSION)
                    require(input.readUTF() == source.sourceId && input.readUTF() == source.generation)
                    val count = input.readInt()
                    require(count == source.entries && count in 1..100_000)
                    val groupCount = input.readInt()
                    require(groupCount in 1..count)
                    val groups = List(groupCount) {
                        if (it % 128 == 0) checkActive()
                        PlaylistGroup(input.readUTF(), input.readUTF(), input.readInt())
                    }
                    val rows = List(count) { ordinal ->
                        if (ordinal % 128 == 0) checkActive()
                        val id = input.readUTF()
                        val title = input.readUTF()
                        val number = if (input.readBoolean()) input.readUTF() else null
                        val group = groups[input.readInt()].id
                        PlaylistListing(PlaylistRef(source.sourceId, source.generation, ordinal, id), title, number, group)
                    }
                    val checksum = crc.value
                    require(input.readLong() == checksum && input.read() == -1)
                    PlaylistIndex.restore(source.sourceId, source.generation, groups, rows)
                }
            }.also { path.setLastModified(System.currentTimeMillis()) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { atomic.delete(); null }
    }

    private fun write(index: PlaylistIndex, checkActive: () -> Unit) {
        val path = file(index.sourceId) ?: return
        if (index.estimatedBytes() > 32L * 1024 * 1024) return
        val atomic = AtomicFile(path)
        var raw: FileOutputStream? = null
        try {
            directory?.mkdirs()
            val stream = atomic.startWrite()
            raw = stream
            val crc = CRC32()
            val out = DataOutputStream(CheckedOutputStream(BufferedOutputStream(stream), crc))
            out.writeInt(MAGIC); out.writeInt(VERSION)
            out.writeUTF(index.sourceId); out.writeUTF(index.generation)
            out.writeInt(index.count); out.writeInt(index.groups.size)
            val groupIds = index.groups.mapIndexed { i, group -> group.id to i }.toMap()
            index.groups.forEach { group ->
                out.writeUTF(group.id); out.writeUTF(group.name); out.writeInt(group.count)
            }
            index.snapshotRows().forEachIndexed { i, row ->
                if (i % 128 == 0) {
                    checkActive()
                    out.flush()
                    require(stream.channel.size() <= MAX_FILE)
                }
                out.writeUTF(row.ref.stableId); out.writeUTF(row.title)
                out.writeBoolean(row.number != null); row.number?.let(out::writeUTF)
                out.writeInt(groupIds.getValue(row.groupId))
            }
            out.writeLong(crc.value); out.flush()
            require(stream.channel.size() <= MAX_FILE)
            atomic.finishWrite(stream); raw = null
            val files = directory?.listFiles()?.filter { it.name.endsWith(".idx") }?.sortedByDescending { it.lastModified() }.orEmpty()
            var total = 0L
            files.forEachIndexed { i, saved ->
                total += saved.length()
                if (i >= 4 || total > 24L * 1024 * 1024) AtomicFile(saved).delete()
            }
        } catch (e: CancellationException) {
            raw?.let(atomic::failWrite); throw e
        } catch (_: Exception) { raw?.let(atomic::failWrite) }
    }

    companion object {
        private const val MAGIC = 0x4c554e41
        private const val VERSION = 1
        private const val MAX_FILE = 8L * 1024 * 1024
    }
}
