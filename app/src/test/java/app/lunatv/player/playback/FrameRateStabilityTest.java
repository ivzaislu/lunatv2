package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class FrameRateStabilityTest {
    @Test public void requiresThreeConsecutiveSamples(){
        FrameRateStability s=new FrameRateStability();
        assertEquals(-1,s.sample(25),0);assertEquals(-1,s.sample(25),0);
        assertEquals(25,s.sample(25),0);
        assertEquals(-1,s.sample(50),0);assertEquals(-1,s.sample(50),0);
        assertEquals(50,s.sample(50),0);
    }
    @Test public void doesNotMixFractionalAndInteger(){
        FrameRateStability s=new FrameRateStability();
        s.sample(23.976f);s.sample(23.976f);
        assertEquals(-1,s.sample(24),0);
        assertEquals(-1,s.sample(24),0);assertEquals(24,s.sample(24),0);
        s.reset();assertEquals(-1,s.sample(24),0);
    }
    @Test public void missingMetadataIsBounded(){
        FrameRateStability s=new FrameRateStability();
        for(int i=0;i<7;i++){s.sample(-1);assertFalse(s.missingForLong());}
        s.sample(-1);assertTrue(s.missingForLong());s.sample(50);assertFalse(s.missingForLong());
    }
}
