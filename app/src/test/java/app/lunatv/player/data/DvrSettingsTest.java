package app.lunatv.player.data;
import android.content.Context;
import android.content.SharedPreferences;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class DvrSettingsTest {
    @Test public void defaultsOffPersistsPaddingAndTracksEnableCycles(){
        SharedPreferences store=RuntimeEnvironment.getApplication().getSharedPreferences("dvr-settings-test",Context.MODE_PRIVATE);store.edit().clear().commit();
        DvrSettings settings=new DvrSettings(store);assertFalse(settings.enabled());settings.setBeforeMinutes(2);settings.setAfterMinutes(5);settings.setGigabytes(16);settings.setEnabled(true);long revision=settings.revision();settings.setEnabled(true);assertEquals(revision,settings.revision());
        DvrSettings restored=new DvrSettings(store);assertTrue(restored.enabled());assertEquals(2,restored.beforeMinutes());assertEquals(5,restored.afterMinutes());assertEquals(16L*1024*1024*1024,restored.bytesLimit());
        settings.setEnabled(false);settings.setEnabled(true);assertTrue(settings.revision()>revision);assertThrows(IllegalArgumentException.class,()->settings.setBeforeMinutes(31));assertThrows(IllegalArgumentException.class,()->settings.setGigabytes(1));
        store.edit().putInt("before",-1).putInt("gigabytes",1).commit();assertEquals(0,restored.beforeMinutes());assertEquals(8,restored.gigabytes());
    }
}
