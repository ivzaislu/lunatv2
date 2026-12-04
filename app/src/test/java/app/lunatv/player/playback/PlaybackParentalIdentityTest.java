package app.lunatv.player.playback;
import android.app.Activity;
import android.content.Context;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import app.lunatv.player.data.*;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.MediaEntry;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PlaybackParentalIdentityTest {
    public static class Screen extends Activity {public void onCreate(android.os.Bundle state){setTheme(android.R.style.Theme_Material);super.onCreate(state);}}
    private static void set(Object owner,String name,Object value)throws Exception{Field field=PlaybackController.class.getDeclaredField(name);field.setAccessible(true);field.set(owner,value);}
    @Test public void newLockedVodKeepsRequestedPositionInsteadOfCapturingPreviousMedia()throws Exception{
        Context app=RuntimeEnvironment.getApplication();app.getSharedPreferences("parental",Context.MODE_PRIVATE).edit().putString("record","unreadable").commit();ActivityController<Screen> screen=Robolectric.buildActivity(Screen.class).setup();Activity activity=screen.get();AppServices services=AppServices.get(activity);services.parental.initialize();
        PlaybackController controller=new PlaybackController(activity,new PlayerView(activity),new PlaybackSettings(app.getSharedPreferences("playback",Context.MODE_PRIVATE),null),(state,attempt)->{});AtomicInteger oldPositionReads=new AtomicInteger(),released=new AtomicInteger();
        ExoPlayer previous=(ExoPlayer)Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),new Class<?>[]{ExoPlayer.class},(proxy,method,args)->{switch(method.getName()){case "getCurrentMediaItem":return new MediaItem.Builder().setMediaId("previous").build();case "getCurrentPosition":oldPositionReads.incrementAndGet();return 9000L;case "getDuration":return 10000L;case "release":released.incrementAndGet();return null;default:throw new AssertionError("Unexpected old player call: "+method.getName());}});
        try{set(controller,"player",previous);set(controller,"expectedMediaId","previous");controller.playVod(new Channel("Next","https://invalid.example/next.ts","","",""),3000,null,ParentalPolicy.Target.media("source",MediaEntry.Kind.MOVIE,"","next"));assertEquals(PlaybackController.State.LOCKED,controller.state());assertEquals(3000,controller.positionMs());assertEquals(0,controller.durationMs());assertEquals(0,oldPositionReads.get());assertEquals(1,released.get());}finally{controller.release();screen.pause().stop().destroy();}
    }
}
