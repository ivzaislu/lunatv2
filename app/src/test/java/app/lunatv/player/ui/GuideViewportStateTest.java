package app.lunatv.player.ui;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class GuideViewportStateTest {
    private static List<List<String>> emptyRows(int count){
        return Collections.nCopies(count,Collections.emptyList());
    }
    @Test public void oldTicketAndWrongRowCannotCompletePendingRequest(){
        GuideViewportState s=new GuideViewportState();
        long old=s.begin(4,2),current=s.begin(5,2);
        assertFalse(s.accept(old,4,emptyRows(2)));
        assertFalse(s.accept(current,4,emptyRows(2)));
        assertTrue(s.loading());
        assertTrue(s.accept(current,5,emptyRows(2)));
        assertFalse(s.loading());assertFalse(s.failed());
    }
    @Test public void duplicateCannotOverwriteCompletedResult(){
        GuideViewportState s=new GuideViewportState();
        long id=s.begin(0,1);
        assertTrue(s.accept(id,0,emptyRows(1)));
        assertFalse(s.accept(id,0,null));assertFalse(s.failed());
    }
    @Test public void failedRequestStopsLoadingAndNextRequestClearsError(){
        GuideViewportState s=new GuideViewportState();
        long id=s.begin(0,1);
        assertTrue(s.accept(id,0,null));assertFalse(s.loading());assertTrue(s.failed());
        long next=s.begin(0,1);assertTrue(s.loading());assertFalse(s.failed());
        assertTrue(s.accept(next,0,emptyRows(1)));assertFalse(s.failed());
    }
    @Test public void incompleteExtraAndNullRowsAreErrorsNotLoading(){
        GuideViewportState s=new GuideViewportState();
        for(List<List<String>> rows:Arrays.asList(emptyRows(1),emptyRows(3),Arrays.asList(Collections.<String>emptyList(),null))){
            long id=s.begin(0,2);
            assertTrue(s.accept(id,0,rows));assertTrue(s.failed());assertFalse(s.loading());
        }
    }
    @Test public void deactivateInvalidatesPendingRequest(){
        GuideViewportState s=new GuideViewportState();
        long id=s.begin(0,1);s.deactivate();
        assertFalse(s.accept(id,0,emptyRows(1)));assertFalse(s.loading());assertFalse(s.failed());
    }
    @Test public void emptyViewportDoesNotAcceptUnrequestedData(){
        GuideViewportState s=new GuideViewportState();
        long id=s.begin(0,0);
        assertFalse(s.loading());assertFalse(s.accept(id,0,emptyRows(0)));
        assertFalse(s.failed());
    }
}
