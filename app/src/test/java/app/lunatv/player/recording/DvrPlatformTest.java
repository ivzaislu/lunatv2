package app.lunatv.player.recording;
import android.app.PendingIntent;
import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class DvrPlatformTest {
    @Test public void stopNotificationIdentityIsBoundToJob(){
        Context context=RuntimeEnvironment.getApplication();String first="11111111-1111-1111-1111-111111111111",second="22222222-2222-2222-2222-222222222222";
        PendingIntent old=DvrPlatform.stopAction(context,first),next=DvrPlatform.stopAction(context,second);
        assertNotEquals(old,next);assertEquals(old,DvrPlatform.stopAction(context,first));
    }
}
