package app.lunatv.player.data;
import android.content.Context;
import app.lunatv.player.playback.RemoteBinding;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class RemoteSettingsTest {
    private android.content.SharedPreferences prefs;
    private RemoteSettings settings;
    @Before public void setup(){prefs=RuntimeEnvironment.getApplication().getSharedPreferences("remote-test",Context.MODE_PRIVATE);prefs.edit().clear().commit();settings=new RemoteSettings(prefs);}
    @Test public void defaultsPreserveRequestedDrawerAndZapping(){
        assertSame(RemoteBinding.Action.CHANNELS,settings.action(RemoteBinding.Key.LEFT));
        assertSame(RemoteBinding.Action.NEXT,settings.action(RemoteBinding.Key.UP));
        assertSame(RemoteBinding.Action.PREVIOUS,settings.action(RemoteBinding.Key.DOWN));
        assertSame(RemoteBinding.Action.OSD,settings.action(RemoteBinding.Key.OK));
    }
    @Test public void customBindingsPersistIndependentlyAndReset(){
        settings.setAction(RemoteBinding.Key.RIGHT,RemoteBinding.Action.GUIDE);
        settings.setAction(RemoteBinding.Key.INFO,RemoteBinding.Action.NONE);
        RemoteSettings reopened=new RemoteSettings(prefs);
        assertSame(RemoteBinding.Action.GUIDE,reopened.action(RemoteBinding.Key.RIGHT));
        assertSame(RemoteBinding.Action.NONE,reopened.action(RemoteBinding.Key.INFO));
        assertSame(RemoteBinding.Action.CHANNELS,reopened.action(RemoteBinding.Key.LEFT));
        reopened.reset();assertSame(RemoteBinding.Action.OSD,settings.action(RemoteBinding.Key.RIGHT));
        assertSame(RemoteBinding.Action.INFO,settings.action(RemoteBinding.Key.INFO));
    }
    @Test public void invalidStoredValueFallsBackToDefault(){
        prefs.edit().putString("LEFT","invalid").commit();
        assertSame(RemoteBinding.Action.CHANNELS,settings.action(RemoteBinding.Key.LEFT));
        assertThrows(IllegalArgumentException.class,()->settings.setAction(RemoteBinding.Key.LEFT,null));
    }
}
