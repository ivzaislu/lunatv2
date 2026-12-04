package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class HistoryGateTest {
    @Test public void onlySuccessfulPlaybackOncePerTune(){
        HistoryGate g=new HistoryGate();g.newTune();
        assertFalse(g.claim(false,true));assertTrue(g.claim(true,true));
        assertFalse(g.claim(false,true));assertFalse(g.claim(true,true));
        g.newTune();assertTrue(g.claim(true,true));
    }
    @Test public void disabledHistoryDoesNotRetroactivelyRecord(){
        HistoryGate g=new HistoryGate();g.newTune();
        assertFalse(g.claim(true,false));assertFalse(g.claim(true,true));
        g.newTune();assertTrue(g.claim(true,true));
    }
}
