package app.lunatv.player.ui;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
public class ProgrammeDetailsViewTest {
    private ActivityController<Activity> screen;
    private ProgrammeDetailsView view;
    private int[] calls;

    @Before public void setup(){
        screen=Robolectric.buildActivity(Activity.class).setup();
        Activity activity=screen.get();
        view=new ProgrammeDetailsView(activity);
        calls=new int[]{0,0};
        view.setGuideActions(()->calls[0]++,()->calls[1]++);
        activity.setContentView(view);
        View decor=activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(1280,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY));
        decor.layout(0,0,1280,720);
        assertTrue("Panel must be focusable",view.isFocusable());
        assertTrue("Panel must receive focus before dispatch",view.requestFocus());
        assertTrue("Panel must own focus",view.isFocused());
        assertTrue("Panel must have layout bounds",view.getWidth()>0&&view.getHeight()>0);
        assertTrue("Panel must be attached to a window",view.isAttachedToWindow());
    }
    @After public void cleanup(){if(screen!=null)screen.pause().stop().destroy();}
    private static KeyEvent down(int key,int repeat){return new KeyEvent(1,2,KeyEvent.ACTION_DOWN,key,repeat);}
    @Test public void mainPanelAcceptsFocusAndReturnsOnLeftOnlyOnce(){
        assertTrue(view.isFocusable());
        assertTrue(view.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_LEFT,0)));
        assertTrue(view.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_LEFT,1)));
        assertTrue(view.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_LEFT)));
        assertEquals(1,calls[0]);assertEquals(0,calls[1]);
    }
    @Test public void panelActionsAndScrollDoNotLeakToPlayback(){
        for(int key:new int[]{KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT}){
            assertTrue(view.dispatchKeyEvent(down(key,0)));
            assertTrue(view.dispatchKeyEvent(down(key,1)));
        }
        assertEquals(0,calls[0]);assertEquals(0,calls[1]);
        for(int key:new int[]{KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_INFO}){
            assertTrue(view.dispatchKeyEvent(down(key,0)));
            assertTrue(view.dispatchKeyEvent(down(key,1)));
            assertTrue(view.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key)));
        }
        assertEquals(3,calls[1]);assertEquals(0,calls[0]);
    }
}
