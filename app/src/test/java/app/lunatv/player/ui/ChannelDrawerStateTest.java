package app.lunatv.player.ui;
import app.lunatv.player.model.*;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;
public class ChannelDrawerStateTest {
    private StoredChannel row(String source,String id){return new StoredChannel(1,source,id,new Channel(id,"https://example.test/live","News",id,""),ChannelPreferences.DEFAULT,IptvSource.Type.M3U);}
    @Test public void opensOnPlayingChannelAndGroup(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1"),b=row("a","2");
        n.replace(Arrays.asList(a,b),Collections.emptyList());n.browse(ChannelNavigation.categoryGroup("a","News"));n.select(b);n.browse(ChannelNavigation.ALL);
        ChannelDrawerState d=new ChannelDrawerState(n);d.open();
        assertEquals(ChannelNavigation.categoryGroup("a","News"),d.group());assertEquals(1,d.focusedIndex());
    }
    @Test public void browsingDrawerDoesNotChangePlaybackOrGuide(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1"),b=row("b","2");
        n.replace(Arrays.asList(a,b),Collections.emptyList());n.select(a);
        ChannelDrawerState d=new ChannelDrawerState(n);d.open();d.showGroups();d.chooseGroup(ChannelNavigation.sourceGroup("b"));
        assertSame(a,n.playing());assertEquals(ChannelNavigation.ALL,n.playbackGroup());assertEquals(ChannelNavigation.ALL,n.browsingGroup());
        assertSame(b,d.choose(0));assertSame(b,n.playing());assertEquals(ChannelNavigation.sourceGroup("b"),n.playbackGroup());
        assertEquals(ChannelNavigation.ALL,n.browsingGroup());
    }
    @Test public void refreshRetainsFocusByIdentityAndFallsBackIfGroupRemoved(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1"),b=row("a","2"),c=row("b","3");
        n.replace(Arrays.asList(a,b,c),Collections.emptyList());n.browse(ChannelNavigation.sourceGroup("a"));n.select(a);
        ChannelDrawerState d=new ChannelDrawerState(n);d.open();d.remember(1);
        n.replace(Arrays.asList(b,a,c),Collections.emptyList());d.reconcile();assertEquals(0,d.focusedIndex());
        n.replace(Collections.singletonList(c),Collections.emptyList());d.reconcile();assertEquals(ChannelNavigation.ALL,d.group());assertSame(c,d.rows().get(0));
    }
    @Test public void refreshReportsLostFocusButNotReordering(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1"),b=row("a","2");
        n.replace(Arrays.asList(a,b),Collections.emptyList());n.select(a);
        ChannelDrawerState d=new ChannelDrawerState(n);d.open();d.remember(1);
        n.replace(Arrays.asList(b,a),Collections.emptyList());assertFalse(d.reconcile());assertEquals(0,d.focusedIndex());
        n.replace(Collections.singletonList(a),Collections.emptyList());assertTrue(d.reconcile());assertEquals(0,d.focusedIndex());assertSame(a,n.playing());
        assertFalse(d.reconcile());
    }
    @Test public void refreshReportsEmptyAndRemovedGroup(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1"),b=row("b","2");
        n.replace(Arrays.asList(a,b),Collections.emptyList());n.select(a);
        ChannelDrawerState d=new ChannelDrawerState(n);d.open();d.chooseGroup(ChannelNavigation.sourceGroup("b"));
        n.replace(Collections.singletonList(a),Collections.emptyList());assertTrue(d.reconcile());assertEquals(ChannelNavigation.ALL,d.group());
        n.replace(Collections.emptyList(),Collections.emptyList());assertTrue(d.reconcile());assertEquals(-1,d.focusedIndex());assertFalse(d.reconcile());
    }
    @Test public void groupPageAndEmptyRowsCannotTune(){
        ChannelNavigation n=new ChannelNavigation();ChannelDrawerState d=new ChannelDrawerState(n);d.open();assertNull(d.choose(0));
        d.showGroups();assertNull(d.choose(0));assertTrue(d.showingGroups());
    }
}
