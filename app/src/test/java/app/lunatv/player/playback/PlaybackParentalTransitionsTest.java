package app.lunatv.player.playback;
import android.app.*;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import app.lunatv.player.ui.ParentalAccess;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PlaybackParentalTransitionsTest {
    public static class Screen extends Activity {public void onCreate(android.os.Bundle state){setTheme(android.R.style.Theme_Material);super.onCreate(state);}}
    private ActivityController<Screen> screen;private Screen activity;private ParentalService service;private ParentalAccess access;private final List<PlaybackController> controllers=new ArrayList<>();
    @Before public void setup(){Application app=RuntimeEnvironment.getApplication();service=ParentalFixtures.configured(app);service.updatePolicy("1234".toCharArray(),p->p.mode(ParentalPolicy.Mode.SELECTED).ageLimit(12));access=new ParentalAccess(app,service);screen=Robolectric.buildActivity(Screen.class).setup();activity=screen.get();}
    @After public void cleanup(){for(PlaybackController c:controllers)c.release();screen.pause().stop().destroy();}
    private PlaybackController controller(){PlaybackController c=new PlaybackController(activity,new PlayerView(activity),new PlaybackSettings(activity.getSharedPreferences("playback",0),null),(state,attempt)->{},null,service,access);controllers.add(c);return c;}
    private static Object get(PlaybackController owner,String name)throws Exception{Field field=PlaybackController.class.getDeclaredField(name);field.setAccessible(true);return field.get(owner);}
    private static void set(PlaybackController owner,String name,Object value)throws Exception{Field field=PlaybackController.class.getDeclaredField(name);field.setAccessible(true);field.set(owner,value);}
    private static ParentalPolicy.Target film(String id,int age){return ParentalPolicy.Target.media("source",MediaEntry.Kind.MOVIE,"",id).age(age);}
    private static Channel resolved(int age){return new Channel("Synthetic","","","","","","","","",0,Collections.emptyMap(),Collections.singletonMap("lunatv_vod_age",Integer.toString(age)));}
    private static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
    private static void waitResolver(PlaybackController c)throws Exception{Future<?> resolving=(Future<?>)get(c,"resolving");assertNotNull(resolving);resolving.get(5,TimeUnit.SECONDS);idle();}
    @Test public void freshlyResolvedHigherAgeLocksBeforePreparingPlayer()throws Exception{PlaybackController c=controller();c.playVod(resolved(0),3000,()->resolved(18),film("movie",0));waitResolver(c);assertEquals(PlaybackController.State.LOCKED,c.state());assertNull(get(c,"player"));assertEquals(3000,c.positionMs());assertEquals(18,((ParentalPolicy.Target)get(c,"parentalTarget")).minimumAge);assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());}
    @Test public void releasedControllerIgnoresLateResolverWithoutPinDialog()throws Exception{PlaybackController c=controller();CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);AlertDialog before=ShadowAlertDialog.getLatestAlertDialog();try{c.playVod(resolved(0),0,()->{entered.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException stopped){}return resolved(18);},film("old",0));assertTrue(entered.await(5,TimeUnit.SECONDS));ExecutorService worker=(ExecutorService)get(c,"resolverWorker");c.release();release.countDown();assertTrue(worker.awaitTermination(5,TimeUnit.SECONDS));idle();assertSame(before,ShadowAlertDialog.getLatestAlertDialog());assertNull(get(c,"player"));}finally{release.countDown();}}
    @Test public void changingTargetIgnoresOldResolvedAgeAndKeepsNewPinRequest()throws Exception{PlaybackController c=controller();CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);try{c.playVod(resolved(0),0,()->{entered.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException stopped){}return resolved(0);},film("old",0));assertTrue(entered.await(5,TimeUnit.SECONDS));c.playVod(resolved(18),2000,null,film("new",18));AlertDialog current=ShadowAlertDialog.getLatestAlertDialog();release.countDown();((ExecutorService)get(c,"resolverWorker")).submit(()->{}).get(5,TimeUnit.SECONDS);idle();assertEquals(PlaybackController.State.LOCKED,c.state());ParentalPolicy.Target target=(ParentalPolicy.Target)get(c,"parentalTarget");assertEquals("new",target.id);assertEquals(18,target.minimumAge);assertEquals(2000,c.positionMs());assertSame(current,ShadowAlertDialog.getLatestAlertDialog());assertTrue(current.isShowing());}finally{release.countDown();}}
    private static void playing(PlaybackController c,ParentalPolicy.Target target,AtomicInteger released)throws Exception{ExoPlayer fake=(ExoPlayer)Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),new Class<?>[]{ExoPlayer.class},(proxy,method,args)->{switch(method.getName()){case "getCurrentMediaItem":return new MediaItem.Builder().setMediaId("current").build();case "getCurrentPosition":return 9000L;case "getDuration":return 10000L;case "release":released.incrementAndGet();return null;default:throw new AssertionError("Unexpected fake player call: "+method.getName());}});set(c,"player",fake);set(c,"expectedMediaId","current");set(c,"finite",true);set(c,"resumePosition",3000L);set(c,"parentalTarget",target);set(c,"state",PlaybackController.State.PLAYING);}
    @Test public void manualLockRetainsCurrentVodPositionAndDisposesProtectedPlayer()throws Exception{PlaybackController c=controller();Object owner=access.token(activity);assertTrue(service.grant(owner,service.verify("1234".toCharArray(),owner)));AtomicInteger released=new AtomicInteger();playing(c,film("current",18),released);service.lock();idle();assertEquals(PlaybackController.State.LOCKED,c.state());assertEquals(9000,c.positionMs());assertEquals(10000,c.durationMs());assertEquals(1,released.get());assertNull(get(c,"player"));}
    @Test public void revocationLocksProtectedPaneAndKeepsUnprotectedPane()throws Exception{PlaybackController protectedPane=controller(),freePane=controller();Object owner=access.token(activity);assertTrue(service.grant(owner,service.verify("1234".toCharArray(),owner)));AtomicInteger protectedReleases=new AtomicInteger(),freeReleases=new AtomicInteger();playing(protectedPane,film("adult",18),protectedReleases);playing(freePane,film("child",6),freeReleases);service.lock();idle();assertEquals(PlaybackController.State.LOCKED,protectedPane.state());assertEquals(1,protectedReleases.get());assertEquals(PlaybackController.State.PLAYING,freePane.state());assertEquals(0,freeReleases.get());assertNotNull(get(freePane,"player"));}
    @Test public void releasingOneLockedPaneKeepsOtherAndLastReleaseDismissesPin(){PlaybackController a=controller(),b=controller();a.playVod(resolved(18),0,null,film("a",18));AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();b.playVod(resolved(18),0,null,film("b",18));assertSame(dialog,ShadowAlertDialog.getLatestAlertDialog());a.release();assertTrue(dialog.isShowing());b.release();idle();assertFalse(dialog.isShowing());assertFalse(access.allowed(activity));}
    @Test public void resumeAfterCancellingLastRetryGetsFreshRecoveryBudget()throws Exception{
        PlaybackController c=controller();AtomicInteger calls=new AtomicInteger();
        c.playVod(resolved(0),4500,()->{calls.incrementAndGet();throw new SourceException(SourceException.Kind.NETWORK);},film("retry",0));
        waitResolver(c);assertEquals(PlaybackController.State.RETRYING,c.state());
        for(int i=1;i<5;i++){Runnable retry=(Runnable)get(c,"pendingRetry");assertNotNull(retry);retry.run();waitResolver(c);}
        assertEquals(5,calls.get());assertEquals(5,((Integer)get(c,"attempts")).intValue());
        Runnable cancelled=(Runnable)get(c,"pendingRetry");c.setPaused(true);assertEquals(PlaybackController.State.PAUSED,c.state());assertNull(get(c,"pendingRetry"));
        cancelled.run();assertEquals(5,calls.get());assertFalse(c.wantsPlayback());
        c.setPaused(false);waitResolver(c);assertEquals(6,calls.get());assertEquals(PlaybackController.State.RETRYING,c.state());
        assertEquals(1,((Integer)get(c,"attempts")).intValue());assertEquals(4500,c.positionMs());assertTrue(c.wantsPlayback());
    }
    @Test public void cancelledRetryCannotConsumeNewerRetryOrResolveAgain()throws Exception{
        PlaybackController c=controller();AtomicInteger calls=new AtomicInteger();
        c.playVod(resolved(0),2000,()->{calls.incrementAndGet();throw new SourceException(SourceException.Kind.NETWORK);},film("retry",0));waitResolver(c);
        Runnable old=(Runnable)get(c,"pendingRetry");c.retry();waitResolver(c);Runnable current=(Runnable)get(c,"pendingRetry");
        assertNotNull(current);assertNotSame(old,current);old.run();assertSame(current,get(c,"pendingRetry"));assertEquals(2,calls.get());
        current.run();waitResolver(c);assertEquals(3,calls.get());assertEquals(2,((Integer)get(c,"attempts")).intValue());
        Runnable later=(Runnable)get(c,"pendingRetry");c.suspend();later.run();assertNull(get(c,"pendingRetry"));assertEquals(3,calls.get());assertFalse(c.wantsPlayback());
    }
    @Test public void manualRetryCapturesCurrentFinitePositionBeforeReplacingSource()throws Exception{
        PlaybackController c=controller();FinitePlaybackFixtures fake=new FinitePlaybackFixtures(c,7250,10000,true);
        set(c,"resumePosition",1000L);set(c,"parentalTarget",film("retry",0));
        java.util.List<Long> positions=new java.util.concurrent.CopyOnWriteArrayList<>();
        set(c,"resolver",(PlaybackController.StreamResolver)()->{positions.add(c.positionMs());return resolved(0);});
        c.retry();waitResolver(c);assertEquals(java.util.Collections.singletonList(7250L),positions);assertEquals(7250,c.positionMs());assertEquals(PlaybackController.State.ERROR,c.state());
        c.restart();waitResolver(c);assertEquals(java.util.Arrays.asList(7250L,0L),positions);assertEquals(0,c.positionMs());
    }
    @Test public void pausedResolverFailureNeverSchedulesBackgroundRetry()throws Exception{
        PlaybackController c=controller();AtomicInteger calls=new AtomicInteger();CountDownLatch entered=new CountDownLatch(1),unblock=new CountDownLatch(1);
        try{c.playVod(resolved(0),3000,()->{calls.incrementAndGet();entered.countDown();try{unblock.await(5,TimeUnit.SECONDS);}catch(InterruptedException stopped){Thread.currentThread().interrupt();}throw new SourceException(SourceException.Kind.NETWORK);},film("paused",0));
            assertTrue(entered.await(5,TimeUnit.SECONDS));c.setPaused(true);unblock.countDown();waitResolver(c);
            assertFalse(c.wantsPlayback());assertNull(get(c,"pendingRetry"));assertEquals(PlaybackController.State.ERROR,c.state());assertEquals(3000,c.positionMs());
            c.setPaused(false);waitResolver(c);assertEquals(2,calls.get());assertEquals(PlaybackController.State.RETRYING,c.state());assertTrue(c.wantsPlayback());
        }finally{unblock.countDown();}
    }
    @Test public void normalRetryKeepsFinitePositionWhileExplicitRestartRequestsZero()throws Exception{PlaybackController c=controller();java.util.List<Long> positions=new java.util.concurrent.CopyOnWriteArrayList<>();PlaybackController.StreamResolver resolver=()->{positions.add(c.positionMs());return resolved(0);};c.playVod(resolved(0),9000,resolver,film("movie",0));waitResolver(c);assertEquals(PlaybackController.State.ERROR,c.state());c.retry();waitResolver(c);c.restart();waitResolver(c);assertEquals(java.util.Arrays.asList(9000L,9000L,0L),positions);assertEquals(0,c.positionMs());assertNull(get(c,"player"));}
    @Test public void explicitRestartWithRevokedAccessDoesNotRecaptureOldPosition()throws Exception{PlaybackController c=controller();Object owner=access.token(activity);assertTrue(service.grant(owner,service.verify("1234".toCharArray(),owner)));AtomicInteger released=new AtomicInteger();playing(c,film("current",18),released);set(c,"channel",resolved(18));service.lock();c.restart();idle();assertEquals(PlaybackController.State.LOCKED,c.state());assertEquals(0,c.positionMs());assertEquals(10000,c.durationMs());assertEquals(1,released.get());assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());}
    @Test public void restartAfterReleaseDoesNotStartResolverAgain()throws Exception{PlaybackController c=controller();AtomicInteger attempts=new AtomicInteger();c.playVod(resolved(0),5000,()->{attempts.incrementAndGet();return resolved(0);},film("movie",0));waitResolver(c);c.release();c.restart();idle();assertEquals(1,attempts.get());assertEquals(5000,c.positionMs());assertNull(get(c,"player"));}
    @Test public void pausedVodAndArchiveIntentIsFalseAtFirstPinState(){for(boolean archive:new boolean[]{false,true}){final PlaybackController[] ref=new PlaybackController[1];java.util.List<Boolean> intents=new java.util.ArrayList<>();PlaybackController c=new PlaybackController(activity,new PlayerView(activity),new PlaybackSettings(activity.getSharedPreferences("playback",0),null),(state,attempt)->{if(state==PlaybackController.State.LOCKED)intents.add(ref[0].wantsPlayback());},null,service,access);ref[0]=c;controllers.add(c);if(archive)c.playArchive(resolved(18),5000,60000,null,film("paused",18),false);else c.playVod(resolved(18),5000,null,film("paused",18),false);assertEquals(java.util.Collections.singletonList(false),intents);assertFalse(c.wantsPlayback());assertEquals(5000,c.positionMs());c.release();}}
}
