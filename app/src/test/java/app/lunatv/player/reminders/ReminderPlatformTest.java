package app.lunatv.player.reminders;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class ReminderPlatformTest {
    @Test public void notificationTargetIdentityDoesNotChangeWhenAnotherReminderIsCreated(){android.content.Context context=RuntimeEnvironment.getApplication();android.app.PendingIntent a=ReminderPlatform.open(context,"a"),b=ReminderPlatform.open(context,"b");assertNotEquals(a,b);assertEquals(a,ReminderPlatform.open(context,"a"));}
}
