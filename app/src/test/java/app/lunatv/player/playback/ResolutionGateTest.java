package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class ResolutionGateTest {
    @Test public void newAttemptRejectsOlderResponse(){
        ResolutionGate gate=new ResolutionGate();long first=gate.next(),second=gate.next();
        assertFalse(gate.current(first));assertTrue(gate.current(second));
    }
    @Test public void cancelRejectsPendingResponse(){
        ResolutionGate gate=new ResolutionGate();long first=gate.next();gate.invalidate();assertFalse(gate.current(first));
    }
}
