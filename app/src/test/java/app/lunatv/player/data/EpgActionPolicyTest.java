package app.lunatv.player.data;

import org.junit.Test;
import static org.junit.Assert.*;

public class EpgActionPolicyTest {
    private static final long NOW=1700000000000L;
    @Test public void reminderRequiresStrictlyFutureStart(){
        assertTrue(EpgActionPolicy.canRemind(NOW+1,NOW+1000,NOW));
        assertFalse(EpgActionPolicy.canRemind(NOW,NOW+1000,NOW));
        assertFalse(EpgActionPolicy.canRemind(NOW-1000,NOW,NOW));
    }
    @Test public void reminderHorizonMatchesServiceAndRejectsBeyond(){
        long h=EpgActionPolicy.REMINDER_HORIZON_MS;
        assertEquals(h,ReminderService.HORIZON);
        assertTrue(EpgActionPolicy.canRemind(NOW+h,NOW+h+1000,NOW));
        assertFalse(EpgActionPolicy.canRemind(NOW+h+1,NOW+h+1000,NOW));
    }
    @Test public void invalidIntervalsAndClockRejectActions(){
        assertFalse(EpgActionPolicy.canRemind(NOW+1000,NOW+1000,NOW));
        assertFalse(EpgActionPolicy.validRange(-1,1000,NOW));
        assertFalse(EpgActionPolicy.validRange(1,1000,0));
    }
    @Test public void recordingAllowsCurrentButNotEndedProgramme(){
        assertTrue(EpgActionPolicy.canRecord(NOW-1000,NOW+1000,NOW,0,0));
        assertFalse(EpgActionPolicy.canRecord(NOW-1000,NOW,NOW,0,0));
    }
    @Test public void recordingIncludesConfiguredPaddingInDurationLimit(){
        long start=NOW+60000,end=start+DvrPolicy.MAX_DURATION_MS;
        assertTrue(EpgActionPolicy.canRecord(start,end,NOW,0,0));
        assertFalse(EpgActionPolicy.canRecord(start,end,NOW,1,1));
    }
    @Test public void recordingRejectsDistantOverflowAndInvalidPadding(){
        long h=DvrPolicy.HORIZON_MS;
        assertFalse(EpgActionPolicy.canRecord(NOW+h+1,NOW+h+1000,NOW,0,0));
        assertFalse(EpgActionPolicy.canRecord(NOW+1,Long.MAX_VALUE,NOW,0,30));
        assertFalse(EpgActionPolicy.canRecord(NOW+1,NOW+1000,NOW,31,0));
    }
}
