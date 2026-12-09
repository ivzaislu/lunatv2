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

    @Synchronized fun read(ref: PlaylistRef, channel: String): List<StalkerApi.EpgEntry>? {
        val file = path(ref, channel)
        val atomic = AtomicFile(file)
        if (!file.exists() && !File(file.path + ".bak").exists()) return null
        return try {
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
                    }.also { require(input.read() == -1) }
                }
            }
        } catch (_: Exception) { atomic.delete(); null }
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
            val stream = atomic.startWrite()
            raw = stream
            val out = DataOutputStream(BufferedOutputStream(stream))
            out.writeInt(1); out.writeLong(now()); out.writeInt(rows.size)
            for (row in rows) {
                out.writeUTF(row.id); out.writeLong(row.startMs); out.writeLong(row.endMs)
                out.writeUTF(row.title); out.writeBoolean(row.description != null)
                row.description?.let(out::writeUTF); out.writeBoolean(row.archived)
            }
            out.flush()
            require(stream.channel.size() <= MAX_BYTES)
            atomic.finishWrite(stream); raw = null
            var total = 0L
            directory.listFiles()?.filter { it.name.endsWith(".epg") }?.sortedByDescending { it.lastModified() }
                ?.forEachIndexed { index, saved ->
                    total += saved.length()
                    if (index >= 128 || total > 12L * 1024 * 1024) AtomicFile(saved).delete()
                }
        } catch (_: Exception) { raw?.let(atomic::failWrite) }
    }

    @Synchronized fun clear(source: String?) {
        val prefix = source?.let(::prefix)
        directory.listFiles()?.filter { it.name.endsWith(".epg") && (prefix == null || it.name.startsWith(prefix + "-")) }
            ?.forEach { AtomicFile(it).delete() }
    }

    companion object { private const val MAX_BYTES = 256L * 1024 }
}
