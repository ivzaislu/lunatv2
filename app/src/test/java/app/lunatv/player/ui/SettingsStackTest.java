package app.lunatv.player.ui;
import org.junit.Test;
import static org.junit.Assert.*;
public class SettingsStackTest {
    @Test public void backRestoresParentFocus(){
        SettingsStack<String> s=new SettingsStack<>();s.open("root");s.remember(4);s.push("playback",2);s.remember(3);s.push("audio",1);
        assertEquals("audio",s.current().page);assertEquals(1,s.current().focus);
        assertTrue(s.back());assertEquals("playback",s.current().page);assertEquals(3,s.current().focus);
        assertTrue(s.back());assertEquals("root",s.current().page);assertEquals(4,s.current().focus);
        assertFalse(s.back());assertFalse(s.isOpen());
    }
    @Test public void newRootClearsOldShortcutHistory(){
        SettingsStack<String> s=new SettingsStack<>();s.open("root");s.push("epg",0);s.open("playback");
        assertEquals("playback",s.current().page);assertFalse(s.back());
        s.open("new");s.close();assertNull(s.current());
    }
    @Test public void clampsFocusAfterRowsChange(){
        assertEquals(-1,SettingsStack.clamp(2,0));assertEquals(0,SettingsStack.clamp(-2,3));assertEquals(2,SettingsStack.clamp(9,3));
    }
}
