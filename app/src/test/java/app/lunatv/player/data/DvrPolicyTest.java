package app.lunatv.player.data;
import org.junit.Test;
import static org.junit.Assert.*;
public class DvrPolicyTest {
    private static final long NOW=1700000000000L;
    @Test public void paddingAndHalfOpenBoundariesDefineConflict(){
        DvrPolicy.Window first=window(NOW+600000,NOW+1200000,1,2);
        assertEquals(NOW+540000,first.start);assertEquals(NOW+1320000,first.end);assertEquals(first.start,first.due);
        assertFalse(DvrPolicy.overlaps(first.start,first.end,first.end,first.end+1));assertTrue(DvrPolicy.overlaps(first.start,first.end,first.end-1,first.end+1));
    }
    private static DvrPolicy.Window window(long start,long end,int before,int after){try{return DvrPolicy.window(start,end,NOW,before,after);}catch(DvrException ex){throw new AssertionError(ex);}}
    @Test public void currentProgrammeStartsNowWithoutPretendingToRecordThePast(){
        DvrPolicy.Window current=window(NOW-3600000,NOW+3600000,30,1);
        assertEquals(NOW,current.start);assertEquals(NOW,current.due);assertEquals(NOW+3660000,current.end);
    }
    @Test public void rejectsExpiredOverlongFarFutureAndOverflowWindows(){
        assertThrows(DvrException.class,()->DvrPolicy.window(NOW-1000,NOW,NOW,0,0));
        assertThrows(DvrException.class,()->DvrPolicy.window(NOW,NOW+DvrPolicy.MAX_DURATION_MS+1,NOW,0,0));
        assertThrows(DvrException.class,()->DvrPolicy.window(NOW+DvrPolicy.HORIZON_MS+1,NOW+DvrPolicy.HORIZON_MS+1000,NOW,0,0));
        assertThrows(DvrException.class,()->DvrPolicy.window(Long.MAX_VALUE-60000,Long.MAX_VALUE,Long.MAX_VALUE-120000,0,1));
        assertFalse(DvrPolicy.tooLate(NOW,NOW+DvrPolicy.LATE_GRACE_MS));assertTrue(DvrPolicy.tooLate(NOW,NOW+DvrPolicy.LATE_GRACE_MS+1));
    }
}
