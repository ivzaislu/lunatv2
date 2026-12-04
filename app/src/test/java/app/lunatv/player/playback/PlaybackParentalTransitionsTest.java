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
}
