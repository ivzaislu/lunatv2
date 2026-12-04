package app.lunatv.player.playback;
import android.content.Context;
import android.content.SharedPreferences;
import app.lunatv.player.data.TimeshiftSettings;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class TimeshiftSettingsTest {
    @Test public void defaultsOffPersistsBudgetsAndRejectsUnsupportedValues(){
        SharedPreferences store=RuntimeEnvironment.getApplication().getSharedPreferences("timeshift-test",Context.MODE_PRIVATE);store.edit().clear().commit();
        TimeshiftSettings settings=new TimeshiftSettings(store);assertFalse(settings.enabled());
        settings.setEnabled(true);settings.setMinutes(15);settings.setMegabytes(256);
        TimeshiftSettings restored=new TimeshiftSettings(store);assertTrue(restored.enabled());assertEquals(900000,restored.limits().windowMs);assertEquals(256L*1024*1024,restored.limits().bytes);
        assertThrows(IllegalArgumentException.class,()->restored.setMinutes(1));assertThrows(IllegalArgumentException.class,()->restored.setMegabytes(0));
        store.edit().putInt("minutes",-1).putInt("megabytes",1).commit();assertEquals(30,restored.minutes());assertEquals(512,restored.megabytes());
    }
}
