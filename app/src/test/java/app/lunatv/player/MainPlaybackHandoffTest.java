package app.lunatv.player;
import android.app.Activity;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.Button;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import app.lunatv.player.playback.*;
import app.lunatv.player.ui.VodActivity;
import app.lunatv.player.ui.VodPlayerActivity;
import java.io.ByteArrayInputStream;
import java.lang.reflect.*;
import java.util.List;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class MainPlaybackHandoffTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private ActivityController<MainActivity> screen;private MainActivity activity;private FiniteLoadFixtures fixture;private StoredChannel row;
    private static Object get(Object target,String name)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);}
    private static void set(Object target,String name,Object value)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
    private Object call(String name,Class<?>[] types,Object... args)throws Exception{Method m=MainActivity.class.getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(activity,args);}
    private static void reset()throws Exception{Field f=AppServices.class.getDeclaredField("instance");f.setAccessible(true);AppServices old=(AppServices)f.get(null);if(old!=null)old.database.close();f.set(null,null);}
    private void drain()throws Exception{for(int n=0;n<3;n++){for(String name:new String[]{"io","guideIo","guideReadIo","viewportIo"})((ExecutorService)get(activity,name)).submit(()->{}).get(5,TimeUnit.SECONDS);CountDownLatch ready=new CountDownLatch(1);AppServices.get(activity).parentalAccess.execute(ready::countDown);assertTrue(ready.await(5,TimeUnit.SECONDS));Shadows.shadowOf(Looper.getMainLooper()).idle();}}
    @Before public void setup()throws Exception{reset();Context context=RuntimeEnvironment.getApplication();context.deleteDatabase("lunatv.db");context.getSharedPreferences("live_navigation",0).edit().clear().commit();context.getSharedPreferences("parental",0).edit().putString("record","unreadable-synthetic-record").commit();AppServices.get(context).parental.initialize();fixture=new FiniteLoadFixtures(context,temp.newFolder());screen=Robolectric.buildActivity(MainActivity.class).setup();activity=screen.get();drain();set(activity,"sources",new SourceService(fixture.db));set(activity,"sourceRegistry",fixture.db.sources());call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));row=fixture.db.channels("finite",false,false).get(0);Channel selected=((java.util.Map<String,Channel>)get(activity,"displays")).get(app.lunatv.player.ui.ChannelNavigation.identity(row));call("tune",new Class<?>[]{Channel.class,boolean.class},selected,true);drain();assertEquals(PlaybackController.State.LOCKED,controller().state());}
    @After public void cleanup()throws Exception{if(screen!=null){screen.pause().stop().destroy();for(String name:new String[]{"io","guideIo","guideReadIo","viewportIo"})assertTrue(((ExecutorService)get(activity,name)).awaitTermination(5,TimeUnit.SECONDS));}if(fixture!=null)fixture.close();reset();}
    private PlaybackController controller()throws Exception{return (PlaybackController)get(activity,"playback");}
    private static View find(View view,String label){if(view instanceof Button&&label.contentEquals(((Button)view).getText()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int n=0;n<group.getChildCount();n++){View match=find(group.getChildAt(n),label);if(match!=null)return match;}}return null;}
    private View vod(){View button=find(activity.getWindow().getDecorView(),activity.getString(R.string.vod_title));assertNotNull(button);return button;}
    private void launchArchive()throws Exception{Intent intent=VodPlayerActivity.archiveIntent(activity,row.sourceId,row.key,new EpgProgramme("channel",1000,2000,"Past","","",""));call("openScreenForResult",new Class<?>[]{Intent.class,int.class},intent,204);}
    private void result(int result,Intent data)throws Exception{call("onActivityResult",new Class<?>[]{int.class,int.class,Intent.class},204,result,data);}
    @Test public void vodLaunchStopsLiveBeforeOnStopAndRejectsDuplicateCallback()throws Exception{PlaybackController old=controller();new FinitePlaybackFixtures(old,5000,10000,true);vod().performClick();assertFalse((Boolean)get(activity,"started"));assertNull(controller());assertNull(get(old,"player"));Intent opened=Shadows.shadowOf(activity).getNextStartedActivity();assertNotNull(opened);assertEquals(VodActivity.class.getName(),opened.getComponent().getClassName());vod().performClick();assertNull(Shadows.shadowOf(activity).getNextStartedActivity());assertTrue((Boolean)get(activity,"resumeAutoplay"));}
    @Test public void archiveLiveResultUpdatesSelectionButWaitsForOnStart()throws Exception{PlaybackController old=controller();new FinitePlaybackFixtures(old,5000,10000,false);launchArchive();assertNull(controller());assertNull(get(old,"player"));assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());screen.pause().stop();result(Activity.RESULT_OK,new Intent().putExtra("archive_live",true).putExtra("source",row.sourceId).putExtra("channel_key",row.key));assertNull(controller());assertTrue((Boolean)get(activity,"resumeAutoplay"));assertEquals(row.key,((StoredChannel)get(activity,"selectedRow")).key);screen.start();assertNull(controller());screen.resume().visible();drain();assertNotNull(controller());assertEquals(PlaybackController.State.LOCKED,controller().state());assertTrue(controller().wantsPlayback());}
    @Test public void returningWithoutExplicitLiveKeepsPauseIntent()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,false);launchArchive();screen.pause().stop();result(Activity.RESULT_CANCELED,null);assertNull(controller());assertFalse((Boolean)get(activity,"resumeAutoplay"));screen.start().resume().visible();drain();assertEquals(PlaybackController.State.LOCKED,controller().state());assertFalse(controller().wantsPlayback());}
    @Test public void liveResultAfterOnStartStillWaitsForOnResume()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,false);launchArchive();screen.pause().stop();screen.start();assertNull(controller());result(Activity.RESULT_OK,new Intent().putExtra("archive_live",true).putExtra("source",row.sourceId).putExtra("channel_key",row.key));assertNull(controller());assertTrue((Boolean)get(activity,"resumeAutoplay"));screen.resume().visible();drain();assertTrue(controller().wantsPlayback());}
    @Test public void unavailableReturnChannelDoesNotReplacePausedSelection()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,false);launchArchive();screen.pause().stop();screen.start();result(Activity.RESULT_OK,new Intent().putExtra("archive_live",true).putExtra("source","removed").putExtra("channel_key","missing"));assertNull(controller());assertEquals(row.key,((StoredChannel)get(activity,"selectedRow")).key);assertFalse((Boolean)get(activity,"resumeAutoplay"));screen.resume().visible();drain();assertFalse(controller().wantsPlayback());}
    @Test public void catalogueAndTuneWhileAwayCannotCreateBackgroundPlayer()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,true);vod().performClick();call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));assertNull(controller());Channel selected=(Channel)get(activity,"selected");assertNotNull(selected);call("tune",new Class<?>[]{Channel.class,boolean.class},selected,false);assertNull(controller());assertFalse((Boolean)get(activity,"resumeAutoplay"));}
    @Test public void pendingTimeshiftIntentIsCapturedBeforeRequestInvalidation()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,true);TimeshiftNavigation nav=(TimeshiftNavigation)get(activity,"timeshiftNavigation");TimeshiftNavigation.Request pending=nav.request(500,false);vod().performClick();assertFalse(nav.current(pending));assertFalse(nav.pending());assertFalse(nav.local());assertFalse((Boolean)get(activity,"resumeAutoplay"));assertNull(controller());screen.pause().stop();screen.start().resume().visible();drain();assertFalse(controller().wantsPlayback());assertNull(get(activity,"timeshiftPlayback"));}
    @Test public void activeTimeshiftLeaseIsReleasedBeforeReturningToLive()throws Exception{try(TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),new TimeshiftLimits(8,3000,4,0,3))){long generation=ring.generation();ring.append(generation,new ByteArrayInputStream(new byte[]{1,2,3,4}),4,0,1000);TimeshiftPlayback range=new TimeshiftPlayback(ring,generation);ring.reset();assertEquals(4,ring.bytes());set(activity,"timeshiftPlayback",range);TimeshiftNavigation nav=(TimeshiftNavigation)get(activity,"timeshiftNavigation");TimeshiftNavigation.Request request=nav.request(500,true);assertTrue(nav.accept(request,0,1000).accepted);new FinitePlaybackFixtures(controller(),500,1000,true);vod().performClick();assertNull(controller());assertNull(get(activity,"timeshiftPlayback"));assertFalse(nav.local());TimeshiftService service=(TimeshiftService)get(activity,"timeshift");((ExecutorService)get(service,"controls")).submit(()->{}).get(5,TimeUnit.SECONDS);assertEquals(0,ring.bytes());assertEquals(TimeshiftService.Phase.STOPPED,service.status().phase);assertTrue((Boolean)get(activity,"resumeAutoplay"));screen.pause().stop();screen.start().resume().visible();drain();assertNull(get(activity,"timeshiftPlayback"));assertTrue(controller().wantsPlayback());}}
}
