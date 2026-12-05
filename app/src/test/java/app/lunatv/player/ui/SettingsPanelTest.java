package app.lunatv.player.ui;

import android.app.Activity;
import android.view.View;
import android.widget.FrameLayout;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
public class SettingsPanelTest {
    private static View row(SettingsPanel panel)throws Exception{
        java.lang.reflect.Field field=SettingsPanel.class.getDeclaredField("buttons");field.setAccessible(true);
        return (View)((java.util.List<?>)field.get(panel)).get(0);
    }
    @Test public void detachedRowsCannotExecuteAfterRefreshBackOrClose()throws Exception{
        ActivityController<Activity> screen=Robolectric.buildActivity(Activity.class).setup();
        try{
            Activity a=screen.get();FrameLayout host=new FrameLayout(a),content=new FrameLayout(a);
            host.addView(content);a.setContentView(host);
            SettingsPanel panel=new SettingsPanel(a,host,content,()->{});
            AtomicInteger root=new AtomicInteger(),child=new AtomicInteger();
            panel.open("Root",()->Collections.singletonList(new SettingsPanel.Row("Root action",null,root::incrementAndGet)));
            View old=row(panel);panel.refresh();old.performClick();assertEquals(0,root.get());
            View refreshed=row(panel);refreshed.performClick();assertEquals(1,root.get());
            panel.push("Child",()->Collections.singletonList(new SettingsPanel.Row("Child action",null,child::incrementAndGet)));
            refreshed.performClick();assertEquals(1,root.get());
            View childRow=row(panel);panel.back();childRow.performClick();refreshed.performClick();
            assertEquals(0,child.get());assertEquals(1,root.get());
            View returned=row(panel);returned.performClick();assertEquals(2,root.get());
            panel.close();returned.performClick();assertEquals(2,root.get());
        }finally{screen.pause().stop().destroy();}
    }
}
