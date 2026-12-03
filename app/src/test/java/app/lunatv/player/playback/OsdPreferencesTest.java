package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class OsdPreferencesTest {
    @Test public void defaultsAndManualDismiss(){
        assertEquals(5,OsdPreferences.timeout(-1));assertEquals(0,OsdPreferences.timeout(0));
        assertEquals(15,OsdPreferences.timeout(15));assertEquals(5,OsdPreferences.timeout(100));
    }
    @Test public void opacityIsBounded(){
        assertEquals(153,OsdPreferences.alpha(60));assertEquals(255,OsdPreferences.alpha(100));
        assertEquals(242,OsdPreferences.alpha(-50));
    }
    @Test public void requiredActionsAlwaysVisible(){
        assertTrue(OsdPreferences.visible(0,0));assertFalse(OsdPreferences.visible(0,OsdPreferences.AUDIO));
        assertTrue(OsdPreferences.visible(OsdPreferences.ALL,OsdPreferences.AUDIO));
        assertEquals(OsdPreferences.ALL,OsdPreferences.actions(-1));
    }
}
