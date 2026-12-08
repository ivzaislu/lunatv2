package app.lunatv.player.data

import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Single producer (blocking SAX callback), single database writer. The producer
 * transfers ownership of a nonempty batch; it must never mutate it afterwards.
 * One queued batch plus one being written, with backpressure on a slow disk.
 * close() always joins the writer before a staging generation can be retired.
 */
internal class EpgBatchWriter<T>(
    private val isActive: () -> Boolean,
    private val write: (List<T>) -> Unit
) : Closeable {
    private val queue = ArrayBlockingQueue<List<T>>(1)
    private val aborted = AtomicBoolean()
    private val failure = AtomicReference<Throwable?>()
    private val stored = AtomicLong()
    private val storage = AtomicLong()
    private var finished = false // producer thread only
    var waitNs: Long = 0
        private set
    val storageNs: Long get() = storage.get()
    val written: Long get() = stored.get()
    private val worker = Thread({
        try {
            while (!aborted.get() && isActive()) {
                val batch = queue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                if (batch.isEmpty()) break // FIFO end marker
                if (aborted.get() || !isActive()) break
                val start = System.nanoTime()
                try {
                    write(batch)
                    stored.addAndGet(batch.size.toLong())
                } finally {
                    storage.addAndGet(System.nanoTime() - start)
                }
            }
        } catch (e: Throwable) {
            failure.set(e)
        }
    }, "LunaEpgWriter").apply { isDaemon = true; start() }

    private fun checkWriter() {
        failure.get()?.let { throw it }
        if (aborted.get() || !isActive()) throw CancellationException("EPG canceled")
    }

    private fun offer(rows: List<T>) {
        val start = System.nanoTime()
        try {
            while (true) {
                checkWriter()
                check(worker.isAlive) { "EPG writer stopped" }
                if (queue.offer(rows, 50, TimeUnit.MILLISECONDS)) {
                    checkWriter()
                    return
                }
            }
        } finally {
            waitNs += System.nanoTime() - start
        }
    }

    fun submit(rows: List<T>) {
        check(!finished)
        require(rows.isNotEmpty())
        offer(rows)
    }

    /** All queued writes must commit successfully before aliases/publication. */
    fun finish() {
        check(!finished)
        finished = true
        offer(emptyList())
        val start = System.nanoTime()
        try {
            while (worker.isAlive) {
                checkWriter()
                worker.join(50)
            }
            checkWriter()
        } finally {
            waitNs += System.nanoTime() - start
        }
    }

    override fun close() {
        // Do not interrupt an active SQLite transaction. Drop pending work on failure
        // or cancellation, then wait for the in-flight write to leave the database.
        aborted.set(true)
        queue.clear()
        var interrupted = false
        while (worker.isAlive) {
            try { worker.join() }
            catch (_: InterruptedException) { interrupted = true }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }
}
