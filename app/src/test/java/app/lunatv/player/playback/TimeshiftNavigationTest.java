package app.lunatv.player.playback;

import org.junit.Test;
import static org.junit.Assert.*;

public class TimeshiftNavigationTest {
    private TimeshiftNavigation playing(){
        TimeshiftNavigation navigation=new TimeshiftNavigation();
        TimeshiftNavigation.Decision entered=navigation.accept(navigation.request(1000,true),0,4000);
        assertTrue(entered.startPlayer);assertTrue(entered.play);return navigation;
    }
    @Test public void delayedSnapshotHonoursMostRecentPauseAndResume(){
        TimeshiftNavigation navigation=new TimeshiftNavigation();
        TimeshiftNavigation.Request request=navigation.request(2000,true);navigation.setPaused(true);
        TimeshiftNavigation.Decision ready=navigation.accept(request,0,4000);
        assertTrue(ready.accepted);assertTrue(ready.startPlayer);assertFalse(ready.play);assertEquals(2000,ready.positionMs);
        request=navigation.request(1000,false);navigation.setPaused(false);
        assertTrue(navigation.accept(request,0,4000).play);
    }
    @Test public void newerSeekRejectsOldCallbackWithoutClearingItsOwnRequest(){
        TimeshiftNavigation navigation=playing();TimeshiftNavigation.Request old=navigation.request(3000,true);
        TimeshiftNavigation.Request current=navigation.request(500,true);navigation.setPaused(true);
        assertFalse(navigation.accept(old,0,6000).accepted);assertTrue(navigation.current(current));assertTrue(navigation.pending());
        TimeshiftNavigation.Decision ready=navigation.accept(current,0,6000);
        assertEquals(500,ready.positionMs);assertFalse(ready.play);assertFalse(navigation.pending());
    }
    @Test public void returnLiveOrStopInvalidatesCallbacksFromOldChannel(){
        TimeshiftNavigation navigation=playing();TimeshiftNavigation.Request stale=navigation.request(2000,true);
        navigation.reset();TimeshiftNavigation.Request current=navigation.request(1000,false);
        assertFalse(navigation.accept(stale,0,4000).accepted);assertTrue(navigation.current(current));
        TimeshiftNavigation.Decision ready=navigation.accept(current,0,2000);assertTrue(ready.accepted);assertFalse(ready.play);
        navigation.reset();assertFalse(navigation.local());assertFalse(navigation.pending());assertFalse(navigation.waiting());assertNull(navigation.continuation(10000,true));
    }
    @Test public void fullBoundaryTrimsLeaseOnceAndWaitsWithoutReplayingLastFrame(){
        TimeshiftNavigation navigation=playing();navigation.ended();
        assertTrue(navigation.waiting());assertEquals(4000,navigation.absolutePosition(3999));assertEquals(4000,navigation.relativePosition(0));
        assertNull(navigation.continuation(4000,false));
        TimeshiftNavigation.Request trim=navigation.continuation(4000,true);assertNotNull(trim);assertEquals(4000,trim.positionMs);
        TimeshiftNavigation.Decision tail=navigation.accept(trim,2000,4000);
        assertTrue(tail.accepted);assertFalse(tail.startPlayer);assertTrue(tail.play);assertEquals(2000,tail.positionMs);
        assertNull(navigation.continuation(4000,true));assertEquals(4000,navigation.absolutePosition(0));
        TimeshiftNavigation.Decision next=navigation.accept(navigation.continuation(6000,false),2000,6000);
        assertTrue(next.startPlayer);assertTrue(next.play);assertEquals(2000,next.positionMs);assertFalse(navigation.waiting());
    }
    @Test public void pauseAtBoundaryBlocksAutomaticContinuationAndWinsOverPendingResult(){
        TimeshiftNavigation navigation=playing();navigation.ended();navigation.setPaused(true);
        assertNull(navigation.continuation(6000,false));navigation.setPaused(false);
        TimeshiftNavigation.Request request=navigation.continuation(6000,false);assertNotNull(request);navigation.setPaused(true);
        TimeshiftNavigation.Decision ready=navigation.accept(request,2000,6000);
        assertTrue(ready.startPlayer);assertFalse(ready.play);assertEquals(2000,ready.positionMs);
    }
    @Test public void expiredBoundaryDoesNotJumpForwardAndRequiresExplicitSeek(){
        TimeshiftNavigation navigation=playing();navigation.ended();
        TimeshiftNavigation.Decision expired=navigation.accept(navigation.continuation(8000,false),5000,8000);
        assertTrue(expired.expired);assertTrue(navigation.expired());assertFalse(expired.startPlayer);assertTrue(navigation.waiting());
        assertEquals(4000,navigation.absolutePosition(0));assertNull(navigation.continuation(12000,true));
        TimeshiftNavigation.Decision selected=navigation.accept(navigation.request(6000,false),5000,8000);
        assertTrue(selected.startPlayer);assertFalse(selected.play);assertFalse(navigation.expired());assertEquals(1000,selected.positionMs);
    }
    @Test public void explicitSeekClampsToRetainedRangeWithoutSwitchingToLive(){
        TimeshiftNavigation navigation=playing();
        assertEquals(0,navigation.accept(navigation.request(0,true),2000,6000).positionMs);
        assertEquals(3999,navigation.accept(navigation.request(9000,true),2000,6000).positionMs);
        assertTrue(navigation.local());assertTrue(navigation.wantsPlayback());
    }
    @Test public void failedTrimCanRetryButStaleFailureCannotCancelNewerIntent(){
        TimeshiftNavigation navigation=playing();navigation.ended();TimeshiftNavigation.Request trim=navigation.continuation(4000,true);
        navigation.failed(trim);assertFalse(navigation.pending());assertNotNull(navigation.continuation(4000,true));
        TimeshiftNavigation.Request seek=navigation.request(2000,false);navigation.failed(trim);assertTrue(navigation.current(seek));
        assertEquals(2000,navigation.accept(seek,0,4000).positionMs);
    }
    @Test public void oldPlayerEndingCannotOverwritePendingSeek(){
        TimeshiftNavigation navigation=playing();TimeshiftNavigation.Request seek=navigation.request(3000,false);navigation.ended();
        assertTrue(navigation.current(seek));assertFalse(navigation.waiting());assertEquals(3000,navigation.requestedPosition());
        TimeshiftNavigation.Decision ready=navigation.accept(seek,2000,6000);assertEquals(1000,ready.positionMs);assertFalse(ready.play);
    }
    @Test public void pausingPendingTrimKeepsWaitingUntilExplicitResume(){
        TimeshiftNavigation navigation=playing();navigation.ended();TimeshiftNavigation.Request trim=navigation.continuation(4000,true);
        navigation.setPaused(true);TimeshiftNavigation.Decision waiting=navigation.accept(trim,2000,4000);
        assertFalse(waiting.startPlayer);assertFalse(waiting.play);assertTrue(navigation.waiting());assertNull(navigation.continuation(8000,false));
        navigation.setPaused(false);TimeshiftNavigation.Request next=navigation.continuation(8000,false);assertEquals(4000,next.positionMs);
        assertEquals(2000,navigation.accept(next,2000,8000).positionMs);
    }
    @Test public void failedReplacementAfterOldPlayerEndedRestoresBoundaryAndPauseIntent(){
        TimeshiftNavigation navigation=playing();TimeshiftNavigation.Request seek=navigation.request(3000,true);
        navigation.ended();assertFalse(navigation.waiting());navigation.setPaused(true);navigation.failed(seek);
        assertTrue(navigation.waiting());assertEquals(4000,navigation.absolutePosition(0));assertFalse(navigation.wantsPlayback());
        assertNull(navigation.continuation(6000,false));navigation.setPaused(false);
        assertEquals(4000,navigation.continuation(6000,false).positionMs);
    }
    @Test public void oldEndSurvivesSupersededFailedSeekButNotSuccessfulReplacement(){
        TimeshiftNavigation navigation=playing();TimeshiftNavigation.Request old=navigation.request(3000,true);navigation.ended();
        TimeshiftNavigation.Request latest=navigation.request(2000,false);navigation.failed(old);assertTrue(navigation.current(latest));
        navigation.failed(latest);assertTrue(navigation.waiting());assertEquals(4000,navigation.absolutePosition(0));
        TimeshiftNavigation.Request newRange=navigation.request(2000,false);assertTrue(navigation.accept(newRange,0,5000).startPlayer);
        navigation.failed(navigation.request(3000,false));assertFalse(navigation.waiting());
    }
    @Test public void seekRequestsEarlierOrLaterRetainedSliceOnlyWhenAvailable(){
        TimeshiftNavigation navigation=new TimeshiftNavigation();navigation.accept(navigation.request(4000,false),2000,6000);
        assertTrue(navigation.needsRange(-1000,0,6000));assertFalse(navigation.needsRange(-1000,2000,6000));
        assertFalse(navigation.needsRange(500,0,8000));assertTrue(navigation.needsRange(4000,0,8000));assertFalse(navigation.needsRange(4000,0,6000));
        assertFalse(navigation.wantsPlayback());navigation.ended();assertTrue(navigation.needsRange(100,2000,6000));
    }
    @Test public void manualRefreshAtBoundaryAlsoWaitsWithoutReplaying(){
        TimeshiftNavigation navigation=playing();navigation.ended();TimeshiftNavigation.Request refresh=navigation.refresh(3999);
        assertTrue(refresh.boundary);assertEquals(4000,refresh.positionMs);assertFalse(navigation.accept(refresh,2000,4000).startPlayer);
        navigation.setPaused(true);TimeshiftNavigation.Decision next=navigation.accept(navigation.refresh(0),2000,6000);
        assertTrue(next.startPlayer);assertFalse(next.play);assertEquals(2000,next.positionMs);
    }
}
