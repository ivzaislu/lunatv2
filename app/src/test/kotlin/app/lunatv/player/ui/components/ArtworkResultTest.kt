package app.lunatv.player.ui.components

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArtworkResultTest {
    @Test fun staticOrFadingResultReplacesImageAndOnlyExplicitRetentionKeepsAMiss() = runBlocking {
        var image: String? = "old"
        deliverArtworkResult({ "new" }, false) { image = it }
        assertEquals("new", image)
        deliverArtworkResult<String>({ null }, true) { image = it }
        assertEquals("new", image)
        deliverArtworkResult<String>({ null }, false) { image = it }
        assertNull(image)
    }

    @Test fun ordinaryLoadFailureUsesTheSameMissPolicy() = runBlocking {
        var image: String? = "old"
        deliverArtworkResult<String>({ error("load failed") }, true) { image = it }
        assertEquals("old", image)
        deliverArtworkResult<String>({ error("load failed") }, false) { image = it }
        assertNull(image)
    }

    @Test fun canceledLoaderDoesNotPublishEvenIfItReturnsAResult() = runBlocking {
        var delivered = false
        val job = launch {
            deliverArtworkResult({
                currentCoroutineContext().cancel()
                "late"
            }, false) { delivered = true }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(delivered)
    }

    @Test fun cancellationExceptionIsNotConvertedToMissingArtwork() = runBlocking {
        var delivered = false
        try {
            deliverArtworkResult<String>({ throw CancellationException("canceled") }, false) { delivered = true }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertFalse(delivered)
        }
    }
}
