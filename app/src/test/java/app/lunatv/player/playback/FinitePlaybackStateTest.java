package app.lunatv.player.playback;
import android.app.Activity;
import androidx.media3.common.*;
import androidx.media3.ui.PlayerView;
import app.lunatv.player.data.*;
import app.lunatv.player.ui.ParentalAccess;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
public class FinitePlaybackStateTest {
    private ActivityController<Activity> screen;private PlaybackController controller;
    @Before public void setup(){screen=Robolectric.buildActivity(Activity.class).setup();Activity a=screen.get();ParentalService parental=ParentalFixtures.configured(a);controller=new PlaybackController(a,new PlayerView(a),new PlaybackSettings(a.getSharedPreferences("playback",0),null),(state,attempt)->{},null,parental,new ParentalAccess(a.getApplication(),parental));}
    @After public void cleanup(){controller.release();screen.pause().stop().destroy();}
    @Test public void endClearsActualPlayerIntentAndStaysEndedOnDuplicateSnapshot()throws Exception{FinitePlaybackFixtures fake=new FinitePlaybackFixtures(controller,10000,10000,true);fake.playbackState=Player.STATE_ENDED;FinitePlaybackFixtures.sync(controller);FinitePlaybackFixtures.sync(controller);assertEquals(PlaybackController.State.ENDED,controller.state());assertFalse(controller.wantsPlayback());assertFalse(fake.playWhenReady);assertEquals(1,fake.pauses);assertEquals(10000,controller.positionMs());}
    @Test public void seekBackAfterEndStaysPausedAndPlayUsesChosenPosition()throws Exception{FinitePlaybackFixtures fake=new FinitePlaybackFixtures(controller,10000,10000,true);fake.playbackState=Player.STATE_ENDED;FinitePlaybackFixtures.sync(controller);controller.seekTo(4000);assertEquals(PlaybackController.State.PAUSED,controller.state());assertEquals(4000,controller.positionMs());assertFalse(fake.playWhenReady);controller.setPaused(false);assertTrue(controller.wantsPlayback());assertTrue(fake.playWhenReady);assertEquals(4000,controller.positionMs());assertEquals(1,fake.seeks);assertEquals(1,fake.plays);}
    @Test public void seekClampsBothBoundsAndPreservesPlayingOrPausedIntent()throws Exception{FinitePlaybackFixtures fake=new FinitePlaybackFixtures(controller,5000,10000,true);controller.seekTo(Long.MAX_VALUE);assertEquals(9999,controller.positionMs());assertTrue(fake.playWhenReady);assertTrue(controller.wantsPlayback());controller.setPaused(true);controller.seekTo(-50);assertEquals(0,controller.positionMs());assertFalse(fake.playWhenReady);assertEquals(PlaybackController.State.PAUSED,controller.state());}
    @Test public void unknownDurationAndForeignSourceCannotSeek()throws Exception{FinitePlaybackFixtures fake=new FinitePlaybackFixtures(controller,5000,C.TIME_UNSET,false);assertFalse(controller.seekable());controller.seekTo(4000);assertEquals(0,fake.seeks);fake.duration=10000;fake.mediaId="obsolete";assertFalse(controller.seekable());controller.seekTo(1000);assertEquals(0,fake.seeks);}
    @Test public void unseekableAndReleasedControllerIgnoreSeek()throws Exception{FinitePlaybackFixtures fake=new FinitePlaybackFixtures(controller,5000,10000,false);fake.seekable=false;controller.seekTo(1000);assertEquals(0,fake.seeks);fake.seekable=true;controller.release();assertFalse(controller.seekable());controller.seekTo(1000);assertEquals(0,fake.seeks);}
}
