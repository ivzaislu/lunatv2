package app.lunatv.player.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import app.lunatv.player.data.*;
import java.util.Collections;
import java.util.List;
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
public class AdvancedSettingsDialogTest {
    private ActivityController<Activity> screen;
    private Activity activity;
    private SettingsPanel panel;
    private AtomicInteger changes;
    @Before public void setup(){
        screen=Robolectric.buildActivity(Activity.class).setup();activity=screen.get();
        FrameLayout host=new FrameLayout(activity),content=new FrameLayout(activity);host.addView(content);activity.setContentView(host);
        panel=new SettingsPanel(activity,host,content,()->{});changes=new AtomicInteger();
    }
    @After public void cleanup(){panel.close();screen.pause().stop().destroy();}
    private void row(int index)throws Exception{
        java.lang.reflect.Field f=SettingsPanel.class.getDeclaredField("buttons");f.setAccessible(true);
        ((View)((List<?>)f.get(panel)).get(index)).performClick();
    }
    private AlertDialog latest(){AlertDialog result=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(result);assertTrue(result.isShowing());return result;}
    private void ok(AlertDialog dialog){dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();}
    @Test public void replacedDialogCannotConsumeNewDialogAndPageVisitCannotRevive(){
        panel.open("Root",Collections::emptyList);SettingsDialog owner=new SettingsDialog(panel);
        AlertDialog first=new AlertDialog.Builder(activity).setMessage("First").create(),second=new AlertDialog.Builder(activity).setMessage("Second").create();
        owner.show(first);owner.show(second);assertFalse(first.isShowing());assertFalse(owner.take(first));assertTrue(second.isShowing());
        panel.refresh();assertTrue(owner.take(second));assertFalse(owner.take(second));
        AlertDialog stale=new AlertDialog.Builder(activity).setMessage("Stale").create();owner.show(stale);
        panel.push("Child",Collections::emptyList);panel.back();assertFalse(owner.take(stale));owner.close();assertFalse(stale.isShowing());
    }
    @Test public void dvrDisableRequiresCurrentChoiceVisit()throws Exception{
        DvrSettings settings=new DvrSettings(activity.getSharedPreferences("test_dvr",0));settings.setEnabled(true);
        DvrSettingsPanel ui=new DvrSettingsPanel(activity,panel,settings,changes::incrementAndGet);ui.open();
        row(0);row(0);AlertDialog stale=latest();panel.back();row(0);row(0);AlertDialog fresh=latest();
        ok(stale);assertTrue(settings.enabled());assertEquals(0,changes.get());
        ok(fresh);assertFalse(settings.enabled());assertEquals(1,changes.get());ok(fresh);assertEquals(1,changes.get());ui.close();
    }
    @Test public void multiviewConfirmationDoesNotToggleAfterLeavingPage()throws Exception{
        MultiviewSettings settings=new MultiviewSettings(activity.getSharedPreferences("test_mv",0));settings.setEnabled(false);
        MultiviewSettingsPanel ui=new MultiviewSettingsPanel(activity,panel,settings,changes::incrementAndGet,null);ui.open();
        row(0);AlertDialog stale=latest();panel.push("Child",Collections::emptyList);panel.back();ok(stale);
        assertFalse(settings.enabled());assertEquals(0,changes.get());row(0);AlertDialog fresh=latest();ok(fresh);
        assertTrue(settings.enabled());assertEquals(1,changes.get());ok(fresh);assertTrue(settings.enabled());assertEquals(1,changes.get());ui.close();
    }
    @Test public void reminderDisableCannotApplyAfterPanelClosed()throws Exception{
        ReminderSettings settings=new ReminderSettings(activity.getSharedPreferences("test_rm",0));settings.setEnabled(true);
        ReminderSettingsPanel ui=new ReminderSettingsPanel(activity,panel,settings,changes::incrementAndGet,null);ui.open();
        row(0);AlertDialog stale=latest();panel.close();ok(stale);assertTrue(settings.enabled());assertEquals(0,changes.get());
        ui.open();row(0);AlertDialog fresh=latest();ok(fresh);assertFalse(settings.enabled());assertEquals(1,changes.get());ui.close();
    }
}
