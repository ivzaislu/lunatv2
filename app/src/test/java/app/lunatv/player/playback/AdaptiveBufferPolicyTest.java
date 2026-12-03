package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class AdaptiveBufferPolicyTest {
    @Test public void escalatesOnlyAfterRepeatedIncidents(){
        AdaptiveBufferPolicy p=new AdaptiveBufferPolicy();
        assertEquals(BufferProfile.BALANCED,p.profile("one"));
        p.incident("one");assertEquals(BufferProfile.BALANCED,p.profile("one"));
        p.incident("one");assertEquals(BufferProfile.STABLE,p.profile("one"));
        for(int i=0;i<100;i++)p.incident("one");
        assertEquals(BufferProfile.STABLE,p.profile("one"));
    }
    @Test public void streamsLearnIndependently(){
        AdaptiveBufferPolicy p=new AdaptiveBufferPolicy();p.incident("one");p.incident("one");
        assertEquals(BufferProfile.BALANCED,p.profile("two"));
        assertEquals(BufferProfile.STABLE,p.profile("one"));
    }
    @Test public void learningCacheIsBounded(){
        AdaptiveBufferPolicy p=new AdaptiveBufferPolicy();p.incident("first");p.incident("first");
        for(int i=0;i<128;i++)p.incident("stream-"+i);
        assertEquals(BufferProfile.BALANCED,p.profile("first"));
    }
}
