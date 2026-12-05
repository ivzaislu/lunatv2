package app.lunatv.player.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class MultiviewChooserStateTest {
    @Test public void replacesPendingPageAndRejectsLateOrDuplicateResponse(){
        MultiviewChooserState state=new MultiviewChooserState();
        MultiviewChooserState.Request old=state.begin(0,0),current=state.begin(1,100);
        assertSame(current,state.saved());assertFalse(state.complete(old));
        assertTrue(state.complete(current));assertFalse(state.complete(current));assertNull(state.saved());
    }
    @Test public void stopPreservesUnfinishedPageForSaveButNotNormalReturn(){
        MultiviewChooserState state=new MultiviewChooserState();
        MultiviewChooserState.Request pending=state.begin(1,200);
        state.stop();assertSame(pending,state.saved());assertFalse(state.complete(pending));
        assertNull(state.start());assertNull(state.saved());
    }
    @Test public void recreatedScreenConsumesRestoredPageOnlyOnce(){
        MultiviewChooserState state=new MultiviewChooserState();state.restore(1,300);
        assertEquals(300,state.saved().offset);
        MultiviewChooserState.Request next=state.start();assertEquals(1,next.slot);assertEquals(300,next.offset);
        assertNull(state.start());assertNull(state.saved());
        MultiviewChooserState.Request fresh=state.begin(next.slot,next.offset);
        assertNotSame(next,fresh);assertFalse(state.complete(next));assertTrue(state.complete(fresh));
    }
    @Test public void invalidSnapshotAndFinishDoNotRestartChooser(){
        MultiviewChooserState state=new MultiviewChooserState();
        for(int[] invalid:new int[][]{{-1,0},{2,0},{0,-100},{0,1}}){
            state.restore(invalid[0],invalid[1]);assertNull(state.start());
            assertNull(state.begin(invalid[0],invalid[1]));
        }
        state.begin(1,0);state.stop();state.discard();assertNull(state.saved());
        state.restore(0,100);state.discard();assertNull(state.start());
    }
}
