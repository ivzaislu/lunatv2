package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class ReminderLaunchTest {
    @Test public void cachedCatalogueOrHistoryCannotConsumeRequestBeforeItsRead(){
        ReminderLaunch gate=new ReminderLaunch();gate.request("source","channel");assertTrue(gate.pending());assertNull(gate.ready());long ticket=gate.beginRead();assertNull(gate.ready());assertTrue(gate.loaded(ticket));assertEquals("channel",gate.ready().key);gate.cancel();assertNull(gate.ready());assertFalse(gate.loaded(ticket));
    }
    @Test public void newTargetAndManualTuneRejectOlderResultsAndErrors(){
        ReminderLaunch gate=new ReminderLaunch();gate.request("a","one");long old=gate.beginRead();gate.request("b","two");long current=gate.beginRead();assertFalse(gate.loaded(old));assertFalse(gate.failed(old));assertNull(gate.ready());assertTrue(gate.loaded(current));assertEquals("two",gate.ready().key);
        gate.cancel();assertFalse(gate.loaded(current));assertFalse(gate.pending());
    }
    @Test public void savedTargetRequiresFreshReadAndInvalidIdsDoNotRemainPending(){
        ReminderLaunch first=new ReminderLaunch();first.request("source","key");ReminderLaunch restored=new ReminderLaunch();restored.request(first.saved().source,first.saved().key);assertNull(restored.ready());long ticket=restored.beginRead();assertTrue(restored.failed(ticket));assertFalse(restored.pending());restored.request("source",null);assertFalse(restored.pending());
    }
}
