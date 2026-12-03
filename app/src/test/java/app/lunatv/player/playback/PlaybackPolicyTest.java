package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class PlaybackPolicyTest {
    @Test public void retriesAreBounded(){
        assertEquals(1000,RetryPolicy.delayMs(0));assertEquals(15000,RetryPolicy.delayMs(4));
        assertEquals(-1,RetryPolicy.delayMs(5));assertEquals(-1,RetryPolicy.delayMs(-1));
    }
    @Test public void permanentHttpErrorsDoNotRetry(){
        assertFalse(RetryPolicy.retryHttpStatus(401));assertFalse(RetryPolicy.retryHttpStatus(403));
        assertFalse(RetryPolicy.retryHttpStatus(404));assertTrue(RetryPolicy.retryHttpStatus(503));
        assertTrue(RetryPolicy.retryHttpStatus(429));
    }
    @Test public void bufferProfilesHaveValidDurations(){
        for(BufferProfile p:BufferProfile.values()){
            assertTrue(p.minMs>=p.startMs);assertTrue(p.minMs>=p.rebufferMs);assertTrue(p.maxMs>=p.minMs);
        }
        assertTrue(BufferProfile.FAST.startMs<BufferProfile.STABLE.startMs);
    }
}
