package app.lunatv.player.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class NextEpisodeRecoveryTest {
    @Test public void onlyUnfinishedSearchIsSaved(){
        NextEpisodeRecovery state=new NextEpisodeRecovery();
        assertFalse(state.saved());state.begin();assertTrue(state.saved());
        state.complete();assertFalse(state.saved());state.stop();assertFalse(state.saved());
    }
    @Test public void stopRetainsPendingForSnapshotButNormalReturnDoesNotRestart(){
        NextEpisodeRecovery state=new NextEpisodeRecovery();
        state.begin();state.stop();assertTrue(state.saved());
        state.start();assertFalse(state.saved());assertFalse(state.afterMetadata());
    }
    @Test public void restoredSearchWaitsForMetadataAndIsConsumedOnce(){
        NextEpisodeRecovery state=new NextEpisodeRecovery();state.restore(true);state.start();
        assertTrue(state.saved());assertTrue(state.afterMetadata());assertFalse(state.afterMetadata());
        state.begin();assertTrue(state.saved());state.complete();assertFalse(state.saved());
    }
    @Test public void pendingRestoreSurvivesAnotherStopAndFinishDiscardsIt(){
        NextEpisodeRecovery state=new NextEpisodeRecovery();state.restore(true);state.start();state.stop();
        assertTrue(state.saved());state.discard();assertFalse(state.saved());
        state.restore(true);state.discard();assertFalse(state.afterMetadata());
    }
}
