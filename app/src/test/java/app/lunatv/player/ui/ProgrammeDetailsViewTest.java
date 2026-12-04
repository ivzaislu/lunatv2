package app.lunatv.player.ui;

import android.view.KeyEvent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
public class ProgrammeDetailsViewTest {
    private static KeyEvent down(int key,int repeat){return new KeyEvent(1,2,KeyEvent.ACTION_DOWN,key,repeat);}
    @Test public void mainPanelAcceptsFocusAndReturnsOnLeftOnlyOnce(){
        ProgrammeDetailsView view=new ProgrammeDetailsView(RuntimeEnvironment.getApplication());
        int[] calls={0,0};view.setGuideActions(()->calls[0]++,()->calls[1]++);
        assertTrue(view.isFocusable());
        assertTrue(view.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_LEFT,0)));
        assertTrue(view.dispatchKeyEvent(down(KeyEvent.KEYCODE_DPAD_LEFT,1)));
        assertTrue(view.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_LEFT)));
        assertEquals(1,calls[0]);assertEquals(0,calls[1]);
    }
    @Test public void panelActionsAndScrollDoNotLeakToPlayback(){
        ProgrammeDetailsView view=new ProgrammeDetailsView(RuntimeEnvironment.getApplication());
        int[] calls={0,0};view.setGuideActions(()->calls[0]++,()->calls[1]++);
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
