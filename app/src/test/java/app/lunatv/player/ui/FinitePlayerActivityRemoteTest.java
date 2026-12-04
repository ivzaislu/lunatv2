package app.lunatv.player.ui;
import android.app.Activity;
import android.content.*;
import android.os.*;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import app.lunatv.player.R;
import app.lunatv.player.data.AppServices;
import app.lunatv.player.playback.FinitePlayerRemote;
import java.lang.reflect.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
public class FinitePlayerActivityRemoteTest {
    private ActivityController<? extends Activity> screen;private Activity activity;private int toggles;
    private static Object field(Object owner,String name)throws Exception{Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
    private static void reset()throws Exception{Field f=AppServices.class.getDeclaredField("instance");f.setAccessible(true);AppServices old=(AppServices)f.get(null);if(old!=null)old.database.close();f.set(null,null);}
    private void open(int mode)throws Exception{reset();Context context=RuntimeEnvironment.getApplication();context.deleteDatabase("lunatv.db");context.getSharedPreferences("parental",0).edit().clear().commit();Intent intent=new Intent();if(mode==2){intent.putExtra("job","missing");screen=Robolectric.buildActivity(DvrPlayerActivity.class,intent).setup();}else{intent.putExtra("source","missing").putExtra("kind","MOVIE").putExtra("parent","").putExtra("id","missing").putExtra("archive",mode==1);screen=Robolectric.buildActivity(VodPlayerActivity.class,intent).setup();}activity=screen.get();((ExecutorService)field(activity,"io")).submit(()->{}).get(5,TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();Field remote=activity.getClass().getDeclaredField("mediaKeys");remote.setAccessible(true);remote.set(activity,new FinitePlayerRemote(new FinitePlayerRemote.Actions(){public void toggle(){toggles++;}public void play(){}public void pause(){}public void seekBy(long offset){}}));}
    private void close()throws Exception{if(screen!=null){screen.pause().stop().destroy();screen=null;}reset();}
    @After public void cleanup()throws Exception{close();}
    private static KeyEvent key(int action,int repeat,long stamp){return new KeyEvent(stamp,stamp+1,action,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,repeat);}
    @Test public void vodArchiveAndDvrDispatchOneTogglePerPhysicalPress()throws Exception{for(int mode=0;mode<3;mode++){open(mode);int before=toggles;assertTrue(activity.dispatchKeyEvent(key(0,0,10)));assertTrue(activity.dispatchKeyEvent(key(0,0,10)));assertTrue(activity.dispatchKeyEvent(key(0,3,10)));assertTrue(activity.dispatchKeyEvent(key(1,0,10)));assertEquals(before+1,toggles);close();}}
    @Test public void windowFocusLossAndStopDoNotTurnHeldContinuationIntoNewCommand()throws Exception{for(int mode=0;mode<3;mode++){open(mode);int before=toggles;activity.dispatchKeyEvent(key(0,0,10));activity.onWindowFocusChanged(false);activity.onWindowFocusChanged(true);activity.dispatchKeyEvent(key(0,2,10));activity.dispatchKeyEvent(key(1,0,10));assertEquals(before+1,toggles);screen.pause().stop();screen.start().resume().visible();activity.dispatchKeyEvent(key(0,4,10));activity.dispatchKeyEvent(key(1,0,10));assertEquals(before+1,toggles);activity.dispatchKeyEvent(key(0,0,20));assertEquals(before+2,toggles);close();}}
    private static View button(View view,String label){if(view instanceof Button&&label.contentEquals(((Button)view).getText()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View result=button(group.getChildAt(i),label);if(result!=null)return result;}}return null;}
    @Test public void delayedRestartButtonCannotChangeStoppedPlayerCompletion()throws Exception{for(int mode=0;mode<3;mode++){open(mode);Field completed=activity.getClass().getDeclaredField("completed");completed.setAccessible(true);completed.setBoolean(activity,true);View restart=button(activity.getWindow().getDecorView(),activity.getString(R.string.vod_restart));assertNotNull(restart);screen.pause().stop();restart.performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();assertTrue(completed.getBoolean(activity));screen.start().resume().visible();close();}}
}
