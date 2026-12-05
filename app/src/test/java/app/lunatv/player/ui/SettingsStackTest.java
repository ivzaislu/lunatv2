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

    @Test public void pageVisitSurvivesRefreshButNotLeavingAndReturning(){
        SettingsStack<String> s=new SettingsStack<>();assertNull(s.pageToken());s.open("root");Object root=s.pageToken();
        s.beginRender();s.remember(2);s.beginRender();assertTrue(s.isCurrentPage(root));
        s.push("child",0);Object child=s.pageToken();assertFalse(s.isCurrentPage(root));assertTrue(s.isCurrentPage(child));
        assertTrue(s.back());assertEquals("root",s.current().page);assertEquals(2,s.current().focus);
        assertFalse(s.isCurrentPage(root));assertFalse(s.isCurrentPage(child));Object returned=s.pageToken();assertTrue(s.isCurrentPage(returned));
        s.open("root");assertFalse(s.isCurrentPage(returned));s.close();assertNull(s.pageToken());assertFalse(s.isCurrentPage(null));
    }
    @Test public void refreshAndPageTransitionsInvalidateOldRows(){
        SettingsStack<String> s=new SettingsStack<>();
        assertNull(s.beginRender());s.open("root");
        Object first=s.beginRender();assertTrue(s.isCurrentRender(first));
        s.remember(4);assertTrue(s.isCurrentRender(first));
        Object refreshed=s.beginRender();assertFalse(s.isCurrentRender(first));assertTrue(s.isCurrentRender(refreshed));
        s.push("child",1);assertFalse(s.isCurrentRender(refreshed));
        Object child=s.beginRender();assertTrue(s.isCurrentRender(child));
        assertTrue(s.back());assertFalse(s.isCurrentRender(child));assertFalse(s.isCurrentRender(refreshed));
        assertEquals(4,s.current().focus);
        Object returned=s.beginRender();s.open("root");assertFalse(s.isCurrentRender(returned));
        Object opened=s.beginRender();s.close();assertFalse(s.isCurrentRender(opened));assertFalse(s.isCurrentRender(null));
    }
}
