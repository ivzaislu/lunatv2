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
    @Test public void asyncPageTokenDoesNotReviveAfterBackButRefreshKeepsIt()throws Exception{
        ActivityController<Activity> screen=Robolectric.buildActivity(Activity.class).setup();
        try{Activity a=screen.get();FrameLayout host=new FrameLayout(a),content=new FrameLayout(a);host.addView(content);a.setContentView(host);
            SettingsPanel panel=new SettingsPanel(a,host,content,()->{});
            panel.open("Root",()->Collections.singletonList(new SettingsPanel.Row("Action",null,()->{})));Object first=panel.pageToken();panel.refresh();assertTrue(panel.isCurrent(first));
            panel.push("Child",Collections::emptyList);assertFalse(panel.isCurrent(first));panel.back();assertFalse(panel.isCurrent(first));assertTrue(panel.isCurrent(panel.pageToken()));
            Object returned=panel.pageToken();panel.close();assertFalse(panel.isCurrent(returned));assertNull(panel.pageToken());
        }finally{screen.pause().stop().destroy();}
    }
    @Test public void emptyPageOwnsFocusAndCloseRestoresBackingFocus()throws Exception{
        ActivityController<Activity> screen=Robolectric.buildActivity(Activity.class).setup();
        try{Activity a=screen.get();FrameLayout host=new FrameLayout(a),content=new FrameLayout(a);host.addView(content);View backing=new View(a);backing.setFocusable(true);content.addView(backing);a.setContentView(host);assertTrue(backing.requestFocus());
            SettingsPanel panel=new SettingsPanel(a,host,content,()->{});java.util.List<SettingsPanel.Row> rows=new java.util.ArrayList<>();
            panel.open("Empty",()->rows);java.lang.reflect.Field f=SettingsPanel.class.getDeclaredField("panel");f.setAccessible(true);View empty=(View)f.get(panel);assertTrue(empty.hasFocus());assertFalse(backing.hasFocus());panel.move(1);assertTrue(empty.hasFocus());
            rows.add(new SettingsPanel.Row("Ready",null,()->{}));panel.refresh();assertTrue(row(panel).hasFocus());rows.clear();panel.refresh();assertTrue(empty.hasFocus());
            panel.close();panel.move(1);assertTrue(backing.hasFocus());assertFalse(panel.isOpen());
        }finally{screen.pause().stop().destroy();}
    }
    @Test public void progressDoesNotRebuildRowsOrChangeFocus()throws Exception{
        ActivityController<Activity> screen=Robolectric.buildActivity(Activity.class).setup();
        try{Activity a=screen.get();FrameLayout host=new FrameLayout(a),content=new FrameLayout(a);host.addView(content);a.setContentView(host);
            SettingsPanel panel=new SettingsPanel(a,host,content,()->{});panel.open("Root",()->Collections.singletonList(new SettingsPanel.Row("Action",null,()->{})));
            View before=row(panel);Object visit=panel.pageToken();assertTrue(before.hasFocus());
            panel.setProgress("Received 100");assertSame(before,row(panel));assertTrue(before.hasFocus());assertTrue(panel.isCurrent(visit));
            java.lang.reflect.Field field=SettingsPanel.class.getDeclaredField("progress");field.setAccessible(true);android.widget.TextView progress=(android.widget.TextView)field.get(panel);
            assertEquals("Received 100",progress.getText().toString());assertEquals(View.VISIBLE,progress.getVisibility());assertFalse(progress.isFocusable());
            panel.setProgress(null);assertEquals(View.GONE,progress.getVisibility());assertTrue(before.hasFocus());
        }finally{screen.pause().stop().destroy();}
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
