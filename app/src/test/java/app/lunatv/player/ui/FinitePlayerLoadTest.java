package app.lunatv.player.ui;
import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.playback.PlaybackController;
import app.lunatv.player.playback.FinitePlaybackFixtures;
import app.lunatv.player.recording.DvrFiles;
import app.lunatv.player.model.MediaEntry;
import java.lang.reflect.*;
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
public class FinitePlayerLoadTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private FiniteLoadFixtures fixture;private ActivityController<? extends Activity> screen;private Activity activity;private CountDownLatch unblock;
    private static Object get(Object target,String name)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);}
    private static void set(Object target,String name,Object value)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
    private static void reset()throws Exception{Field f=AppServices.class.getDeclaredField("instance");f.setAccessible(true);AppServices old=(AppServices)f.get(null);if(old!=null)old.database.close();f.set(null,null);}
    @Before public void setup()throws Exception{reset();Context context=RuntimeEnvironment.getApplication();context.deleteDatabase("lunatv.db");context.getSharedPreferences("parental",0).edit().putString("record","unreadable-synthetic-record").commit();AppServices.get(context).parental.initialize();fixture=new FiniteLoadFixtures(context,temp.newFolder());}
    private void create(int mode,Bundle saved)throws Exception{Intent intent=new Intent();if(mode==2){intent.putExtra("job",fixture.recording);screen=Robolectric.buildActivity(DvrPlayerActivity.class,intent).create(saved);}else{long now=System.currentTimeMillis();intent.putExtra("source",mode==1?"finite":"a").putExtra("kind","MOVIE").putExtra("parent","").putExtra("id","m0").putExtra("archive",mode==1).putExtra("channel_key",fixture.key).putExtra("start",now-120000).putExtra("end",now-60000).putExtra("title","Archive");screen=Robolectric.buildActivity(VodPlayerActivity.class,intent).create(saved);}activity=screen.get();if(mode==2){set(activity,"library",fixture.library);set(activity,"jobs",fixture.jobs);}else{set(activity,"service",fixture.vod);set(activity,"catchup",fixture.catchup);}}
    private ExecutorService io()throws Exception{return (ExecutorService)get(activity,"io");}
    private void block()throws Exception{CountDownLatch entered=new CountDownLatch(1);unblock=new CountDownLatch(1);io().submit(()->{entered.countDown();try{unblock.await(5,TimeUnit.SECONDS);}catch(InterruptedException stopped){}});assertTrue(entered.await(5,TimeUnit.SECONDS));}
    private void start()throws Exception{screen.start().resume().visible();}
    private void drain()throws Exception{for(int i=0;i<5;i++){io().submit(()->{}).get(5,TimeUnit.SECONDS);CountDownLatch auth=new CountDownLatch(1);AppServices.get(activity).parentalAccess.execute(auth::countDown);assertTrue(auth.await(5,TimeUnit.SECONDS));Shadows.shadowOf(Looper.getMainLooper()).idle();if(!(Boolean)get(activity,"preparing"))return;}fail("Initial load did not finish");}
    private void release()throws Exception{unblock.countDown();drain();}
    private void command(int key,long stamp){activity.dispatchKeyEvent(new KeyEvent(stamp,stamp+1,0,key,0));activity.dispatchKeyEvent(new KeyEvent(stamp,stamp+2,1,key,0));}
    private PlaybackController controller()throws Exception{return (PlaybackController)get(activity,"controller");}
    private Button pause()throws Exception{return (Button)get(activity,"pause");}
    private static View find(View view,String text){if(view instanceof Button&&text.contentEquals(((Button)view).getText()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View found=find(group.getChildAt(i),text);if(found!=null)return found;}}return null;}
    private void restart(){View view=find(activity.getWindow().getDecorView(),activity.getString(R.string.vod_restart));assertNotNull(view);view.performClick();}
    private Bundle snapshot()throws Exception{Bundle saved=new Bundle();Method method=activity.getClass().getDeclaredMethod("onSaveInstanceState",Bundle.class);method.setAccessible(true);method.invoke(activity,saved);return saved;}
    @After public void cleanup()throws Exception{if(unblock!=null)unblock.countDown();if(screen!=null)screen.pause().stop().destroy();fixture.close();reset();}
    @Test public void failedVodMetadataCanRetryWithoutLeavingScreen()throws Exception{fixture.db.setSourceEnabled("a",false);create(0,null);start();drain();assertTrue((Boolean)get(activity,"loadFailed"));assertEquals(activity.getString(R.string.vod_retry),pause().getText().toString());fixture.db.setSourceEnabled("a",true);pause().performClick();drain();assertTrue((Boolean)get(activity,"prepared"));assertEquals(PlaybackController.State.LOCKED,controller().state());assertTrue(controller().wantsPlayback());}
    @Test public void failedArchivePreparationCanRetryWithFreshEligibility()throws Exception{fixture.db.setSourceEnabled("finite",false);create(1,null);start();drain();assertTrue((Boolean)get(activity,"loadFailed"));fixture.db.setSourceEnabled("finite",true);command(KeyEvent.KEYCODE_MEDIA_PLAY,10);drain();assertTrue((Boolean)get(activity,"prepared"));assertEquals(PlaybackController.State.LOCKED,controller().state());assertEquals(60000,controller().durationMs());}
    @Test public void failedRecordingOpenCanRetryAfterJobBecomesReady()throws Exception{create(2,null);start();drain();assertTrue((Boolean)get(activity,"loadFailed"));fixture.completeRecording();pause().performClick();drain();assertTrue((Boolean)get(activity,"prepared"));assertEquals(PlaybackController.State.LOCKED,controller().state());assertEquals(6000,controller().positionMs());}
    @Test public void pauseBeforeVodMetadataSurvivesFirstControllerHandoff()throws Exception{create(0,null);block();start();Object pending=get(activity,"loading");command(KeyEvent.KEYCODE_MEDIA_PAUSE,10);assertFalse((Boolean)get(activity,"autoplay"));assertFalse(snapshot().getBoolean("autoplay",true));command(KeyEvent.KEYCODE_MEDIA_PLAY,20);command(KeyEvent.KEYCODE_MEDIA_PAUSE,30);assertSame(pending,get(activity,"loading"));release();assertTrue((Boolean)get(activity,"prepared"));assertFalse(controller().wantsPlayback());assertEquals(PlaybackController.State.LOCKED,controller().state());}
    @Test public void archivePauseBeforeLoadDoesNotAutoplayAfterPin()throws Exception{create(1,null);block();start();command(KeyEvent.KEYCODE_MEDIA_PAUSE,10);release();assertTrue((Boolean)get(activity,"prepared"));assertFalse(controller().wantsPlayback());assertEquals(60000,controller().durationMs());}
    @Test public void recordingPauseBeforeOpenIsHandedToController()throws Exception{fixture.completeRecording();create(2,null);block();start();command(KeyEvent.KEYCODE_MEDIA_PAUSE,10);release();assertTrue((Boolean)get(activity,"prepared"));assertFalse(controller().wantsPlayback());assertEquals(6000,controller().positionMs());}
    @Test public void restartBeforeLoadKeepsZeroInsteadOfStoredResume()throws Exception{fixture.db.vod().saveProgress("a",MediaEntry.Kind.MOVIE,"","m0",6000,10000,false,System.currentTimeMillis());create(0,null);block();start();restart();assertTrue((Boolean)get(activity,"positionChosen"));release();assertEquals(0,controller().positionMs());assertTrue(controller().wantsPlayback());}
    @Test public void loadingSnapshotKeepsChosenPositionAndPlayIntent()throws Exception{Bundle saved=new Bundle();saved.putLong("position",6000);saved.putLong("duration",10000);saved.putBoolean("position_chosen",true);saved.putBoolean("autoplay",true);create(0,saved);block();start();Bundle during=snapshot();assertEquals(6000,during.getLong("position"));assertTrue(during.getBoolean("autoplay"));screen.pause().stop();assertTrue((Boolean)get(activity,"autoplay"));unblock.countDown();screen.start().resume().visible();drain();assertEquals(6000,controller().positionMs());assertTrue(controller().wantsPlayback());}
    @Test public void staleRecordingReadyAfterStopClosesItsReadLease()throws Exception{fixture.completeRecording();create(2,null);block();start();unblock.countDown();io().submit(()->{}).get(5,TimeUnit.SECONDS);assertThrows(DvrFiles.Busy.class,()->fixture.library.delete(fixture.recording));screen.pause().stop();Shadows.shadowOf(Looper.getMainLooper()).idle();assertFalse((Boolean)get(activity,"prepared"));assertTrue(fixture.library.delete(fixture.recording));screen.start().resume().visible();drain();}
    private void endSeekAndResume(int mode)throws Exception{
        if(mode==2)fixture.completeRecording();create(mode,null);start();drain();assertTrue((Boolean)get(activity,"prepared"));
        FinitePlaybackFixtures fake=new FinitePlaybackFixtures(controller(),60000,60000,true);fake.playbackState=androidx.media3.common.Player.STATE_ENDED;FinitePlaybackFixtures.sync(controller());drain();
        assertTrue((Boolean)get(activity,"completed"));assertFalse(fake.playWhenReady);assertEquals(activity.getString(R.string.vod_play),pause().getText().toString());
        if(mode==0)assertTrue(fixture.db.vod().item("a",MediaEntry.Kind.MOVIE,"","m0").completed);
        if(mode==2)assertTrue(fixture.jobs.playback(fixture.recording).completed);
        command(KeyEvent.KEYCODE_MEDIA_REWIND,100);assertFalse((Boolean)get(activity,"completed"));assertEquals(30000,controller().positionMs());assertFalse(fake.playWhenReady);assertEquals(PlaybackController.State.PAUSED,controller().state());
        Method save=activity.getClass().getDeclaredMethod("save");save.setAccessible(true);save.invoke(activity);drain();
        if(mode==0){assertFalse(fixture.db.vod().item("a",MediaEntry.Kind.MOVIE,"","m0").completed);assertEquals(30000,fixture.db.vod().item("a",MediaEntry.Kind.MOVIE,"","m0").positionMs);}
        if(mode==1)assertEquals(30000,fixture.catchup.position("finite",fixture.key,(Long)get(activity,"archiveStart"),(Long)get(activity,"archiveEnd")));
        if(mode==2){assertFalse(fixture.jobs.playback(fixture.recording).completed);assertEquals(30000,fixture.jobs.playback(fixture.recording).positionMs);}
        command(KeyEvent.KEYCODE_MEDIA_PLAY,200);assertTrue(fake.playWhenReady);assertEquals(30000,controller().positionMs());assertEquals(1,fake.seeks);assertEquals(1,fake.plays);
    }
    @Test public void vodEndRewindPauseAndResumeSaveChosenPosition()throws Exception{endSeekAndResume(0);}
    @Test public void archiveEndRewindPauseAndResumeSaveChosenPosition()throws Exception{endSeekAndResume(1);}
    @Test public void dvrEndRewindPauseAndResumeSaveChosenPosition()throws Exception{endSeekAndResume(2);}
    @Test public void nextEpisodeOpensOnlyOnceBeforeActivityStops()throws Exception{create(0,null);set(activity,"kind",MediaEntry.Kind.EPISODE);set(activity,"parent","show");set(activity,"id","e0");start();drain();Button next=(Button)get(activity,"nextButton");assertTrue(next.isEnabled());next.performClick();next.performClick();Intent opened=Shadows.shadowOf(activity).getNextStartedActivity();assertNotNull(opened);assertEquals("a",opened.getStringExtra("source"));assertEquals("EPISODE",opened.getStringExtra("kind"));assertEquals("show",opened.getStringExtra("parent"));assertEquals("e1",opened.getStringExtra("id"));assertNull(Shadows.shadowOf(activity).getNextStartedActivity());assertTrue(activity.isFinishing());assertFalse(next.isEnabled());}
}
