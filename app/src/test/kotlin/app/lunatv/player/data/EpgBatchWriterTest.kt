package app.lunatv.player.data

import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class EpgBatchWriterTest {
    @Test fun finishDrainsInOrderAndCountsOnlyCompletedWrites() {
        val stored = mutableListOf<Int>()
        EpgBatchWriter<Int>({ true }, { stored.addAll(it) }).use { writer ->
            writer.submit(listOf(1, 2))
            writer.submit(listOf(3))
            writer.submit(listOf(4, 5))
            writer.finish()
            assertEquals(listOf(1, 2, 3, 4, 5), stored)
            assertEquals(5L, writer.written)
        }
    }

    @Test fun workerErrorPreventsPublication() {
        EpgBatchWriter<Int>({ true }, { throw IOException("test") }).use { writer ->
            assertThrows(IOException::class.java) {
                writer.submit(listOf(1))
                writer.finish()
            }
            assertEquals(0L, writer.written)
        }
    }

    @Test fun backpressureAndCloseJoinInFlightWriteWithoutDrainingCancelledQueue() {
        val active = AtomicBoolean(true)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val stored = mutableListOf<Int>()
        val writer = EpgBatchWriter<Int>({ active.get() }) {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            stored.addAll(it)
        }
        try {
            writer.submit(listOf(1))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            writer.submit(listOf(2)) // one waiting batch
            active.set(false)
            assertThrows(CancellationException::class.java) { writer.submit(listOf(3)) }
            val closer = Thread {
                closing.countDown()
                writer.close()
                closed.countDown()
            }.apply { start() }
            assertTrue(closing.await(5, TimeUnit.SECONDS))
            assertFalse(closed.await(50, TimeUnit.MILLISECONDS))
            release.countDown()
            closer.join(5000)
            assertFalse(closer.isAlive)
            assertEquals(listOf(1), stored)
            assertEquals(1L, writer.written)
        } finally {
            active.set(false)
            release.countDown()
            writer.close()
        }
    }
}
