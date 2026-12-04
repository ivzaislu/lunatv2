package app.lunatv.player.ui;

import app.lunatv.player.model.*;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class ChannelNavigationTest {
    private static StoredChannel row(String source,String key,String group){
        return new StoredChannel(1,source,key,new Channel(key,"https://example.test/live",group,key,""),ChannelPreferences.DEFAULT,IptvSource.Type.M3U);
    }
    private static List<StoredSource> sources(){return Arrays.asList(new StoredSource("a",IptvSource.Type.M3U,"A",true,0),new StoredSource("b",IptvSource.Type.M3U,"B",true,0));}
    @Test public void sameNamedGroupsAreScopedToPlaylist(){
        ChannelNavigation n=new ChannelNavigation();
        n.replace(Arrays.asList(row("a","1","News"),row("b","1","News")),sources());
        assertEquals(7,n.groups().size());
        n.browse(ChannelNavigation.categoryGroup("a","News"));assertEquals("a",n.visible().get(0).sourceId);
        n.browse(ChannelNavigation.categoryGroup("b","News"));assertEquals("b",n.visible().get(0).sourceId);
    }
    @Test public void refreshRestoresGroupAndFocusByIdentity(){
        ChannelNavigation n=new ChannelNavigation();
        n.replace(Arrays.asList(row("a","1","News"),row("a","2","News")),sources());
        String group=ChannelNavigation.categoryGroup("a","News");
        n.browse(group);n.remember(1);
        n.replace(Arrays.asList(row("a","2","News"),row("a","1","News")),sources());
        assertEquals(group,n.browsingGroup());assertEquals(0,n.focusedIndex());
        n.browse(ChannelNavigation.ALL);n.remember(1);n.browse(group);assertEquals(0,n.focusedIndex());
    }
    @Test public void browsingDoesNotChangePlaybackZapScope(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel one=row("a","1","News"),two=row("a","2","News"),other=row("b","1","News");
        n.replace(Arrays.asList(one,two,other),sources());n.browse(ChannelNavigation.categoryGroup("a","News"));n.select(one);
        n.browse(ChannelNavigation.categoryGroup("b","News"));
        assertSame(two,n.adjacent(1));n.zapped(two);assertSame(one,n.adjacent(1));
        assertSame(one,n.adjacent(-1));assertEquals(-1,n.playingIndex());
    }
    @Test public void deletedGroupFallsBackAndDeletedChannelIsNotSelected(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1","News"),b=row("b","1","News");
        n.replace(Arrays.asList(a,b),sources());n.browse(ChannelNavigation.categoryGroup("a","News"));n.select(a);
        n.replace(Collections.singletonList(b),sources());assertEquals(ChannelNavigation.ALL,n.browsingGroup());
        assertEquals(ChannelNavigation.ALL,n.playbackGroup());assertNull(n.playing());assertSame(b,n.adjacent(1));
        n.replace(Collections.emptyList(),sources());assertNull(n.adjacent(-1));assertEquals(-1,n.focusedIndex());
    }
    @Test public void customGroupAndHiddenRowsAreRespected(){
        StoredChannel base=row("a","1","News");
        StoredChannel custom=new StoredChannel(1,"a","1",base.channel,new ChannelPreferences(false,false,null,"Custom",null),base.sourceType);
        StoredChannel hidden=new StoredChannel(2,"a","2",base.channel,new ChannelPreferences(false,true,null,null,null),base.sourceType);
        ChannelNavigation n=new ChannelNavigation();n.replace(Arrays.asList(custom,hidden),sources());
        assertEquals(1,n.visible().size());n.browse(ChannelNavigation.categoryGroup("a","Custom"));assertSame(custom,n.visible().get(0));
    }
    @Test public void movedPlayingChannelFallsBackToAllWithoutStopping(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1","News");
        n.replace(Collections.singletonList(a),sources());n.browse(ChannelNavigation.categoryGroup("a","News"));n.select(a);
        StoredChannel changed=row("a","1","Movies");n.replace(Collections.singletonList(changed),sources());
        assertSame(changed,n.playing());assertEquals(ChannelNavigation.ALL,n.playbackGroup());
    }
    @Test public void favoritesAreSharedAcrossSourcesAndRefresh(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","one","News"),b=row("b","two","News");
        StoredChannel favorite=new StoredChannel(a.rowId,a.sourceId,a.key,a.channel,new ChannelPreferences(true,false,null,null,null),a.sourceType);
        n.replace(Arrays.asList(favorite,b),sources());n.browse(ChannelNavigation.FAVORITES);
        assertEquals(1,n.visible().size());assertSame(favorite,n.visible().get(0));n.select(favorite);
        n.replace(Arrays.asList(a,b),sources());assertTrue(n.visible().isEmpty());
        assertEquals(ChannelNavigation.ALL,n.playbackGroup());assertSame(a,n.playing());
    }
    @Test public void searchUsesDisplayedNameAndNumberAndPreservesScope(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","one","News"),b=row("b","two","News");
        StoredChannel renamed=new StoredChannel(a.rowId,a.sourceId,a.key,a.channel,new ChannelPreferences(false,false,"НОВОСТИ HD",null,null),a.sourceType);
        StoredChannel numbered=new StoredChannel(b.rowId,b.sourceId,b.key,new Channel("Sports","https://example.test/live","News","two","","","102","","",0,Collections.emptyMap(),Collections.emptyMap()),b.preferences,b.sourceType);
        n.replace(Arrays.asList(renamed,numbered),sources());n.search(" новости  hd ");
        assertEquals(ChannelNavigation.SEARCH,n.browsingGroup());assertSame(renamed,n.visible().get(0));n.select(renamed);
        n.search("102");assertSame(numbered,n.visible().get(0));assertSame(renamed,n.playing());assertEquals(ChannelNavigation.ALL,n.playbackGroup());
        n.replace(Arrays.asList(numbered,renamed),sources());assertSame(numbered,n.visible().get(0));
        n.search("");assertEquals(ChannelNavigation.ALL,n.browsingGroup());assertFalse(n.hasGroup(ChannelNavigation.SEARCH));
    }
    @Test public void searchIsLiteralAndHiddenChannelsAreExcluded(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","100%","News"),b=row("b","100X","News");
        StoredChannel hidden=new StoredChannel(b.rowId,b.sourceId,b.key,b.channel,new ChannelPreferences(false,true,"100%",null,null),b.sourceType);
        n.replace(Arrays.asList(a,hidden),sources());n.search("%");
        assertEquals(1,n.visible().size());assertSame(a,n.visible().get(0));
        n.search("not found");assertTrue(n.visible().isEmpty());assertEquals(-1,n.focusedIndex());
    }

    @Test public void historyIsRecentUniqueAndOnlyContainsVisibleChannels(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","one","News"),b=row("b","one","News"),c=row("a","two","News");
        n.setHistory(Arrays.asList(new HistoryEntry("b","one",4),new HistoryEntry("a","one",3),
            new HistoryEntry("b","one",2),new HistoryEntry("gone","one",1)));
        n.replace(Arrays.asList(a,b,c),sources());n.browse(ChannelNavigation.HISTORY);
        assertEquals(Arrays.asList(b,a),n.visible());
        n.replace(Arrays.asList(a,c),sources());assertEquals(Collections.singletonList(a),n.visible());
    }
    @Test public void historyZapOrderStaysStableWhileRecentOrderChanges(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","one","News"),b=row("a","two","News"),c=row("b","three","News");
        n.replace(Arrays.asList(a,b,c),sources());
        n.setHistory(Arrays.asList(new HistoryEntry("a","one",3),new HistoryEntry("a","two",2),new HistoryEntry("b","three",1)));
        n.browse(ChannelNavigation.HISTORY);n.select(a);
        assertSame(b,n.adjacent(1));n.zapped(b);
        n.setHistory(Arrays.asList(new HistoryEntry("a","two",4),new HistoryEntry("a","one",3),new HistoryEntry("b","three",1)));
        assertSame(c,n.adjacent(1));n.zapped(c);assertSame(a,n.adjacent(1));
        n.setHistory(Collections.emptyList());assertEquals(ChannelNavigation.ALL,n.playbackGroup());assertSame(c,n.playing());
    }


    @Test public void externalLiveSelectsExactSourceAndFallsBackWithoutChangingBrowseGroup(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","1","News"),b=row("b","1","News"),c=row("b","2","News");
        n.replace(Arrays.asList(a,b,c),sources());n.browse(ChannelNavigation.sourceGroup("a"));n.select(a);
        assertSame(b,n.selectExternal("b","1"));assertSame(b,n.playing());
        assertEquals(ChannelNavigation.ALL,n.playbackGroup());assertEquals(ChannelNavigation.sourceGroup("a"),n.browsingGroup());
        assertSame(c,n.adjacent(1));assertSame(a,n.adjacent(-1));
    }
    @Test public void externalLiveKeepsEligibleBrowseScopeAndIndependentFocus(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","1","News"),b=row("b","1","News"),c=row("b","2","News");
        n.replace(Arrays.asList(a,b,c),sources());n.browse(ChannelNavigation.sourceGroup("b"));n.remember(1);
        assertSame(b,n.selectExternal("b","1"));assertEquals(ChannelNavigation.sourceGroup("b"),n.playbackGroup());
        assertEquals(0,n.playingIndex());assertEquals(1,n.focusedIndex());assertSame(c,n.adjacent(-1));
    }
    @Test public void externalLiveRejectsHiddenMissingAndMalformedTargetsWithoutChangingSession(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","1","News"),b=row("b","1","News");
        StoredChannel hidden=new StoredChannel(2,"b","hidden",b.channel,new ChannelPreferences(false,true,null,null,null),b.sourceType);
        n.replace(Arrays.asList(a,b,hidden),sources());n.browse(ChannelNavigation.sourceGroup("b"));n.select(b);
        assertNull(n.selectExternal("b","hidden"));assertNull(n.selectExternal("missing","1"));
        assertNull(n.selectExternal(null,"1"));assertNull(n.selectExternal("b",null));
        assertSame(b,n.playing());assertEquals(ChannelNavigation.sourceGroup("b"),n.playbackGroup());
    }
    @Test public void externalLiveCannotRestartRemovedChannel(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","1","News"),b=row("b","1","News");
        n.replace(Arrays.asList(a,b),sources());assertSame(b,n.selectExternal("b","1"));
        n.replace(Collections.singletonList(a),sources());assertNull(n.selectExternal("b","1"));assertNull(n.playing());
    }

    @Test public void startupRestoresExactGroupAndFocusWithoutStartingPlayback(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","1","News"),b=row("b","1","News"),c=row("b","2","News");
        n.replace(Arrays.asList(c,b,a),sources());
        String group=ChannelNavigation.sourceGroup("b");
        n.restoreBrowsing(group,ChannelNavigation.identity(b),ChannelNavigation.identity(c));
        assertEquals(group,n.browsingGroup());assertEquals(1,n.focusedIndex());
        assertEquals(ChannelNavigation.identity(b),n.focusedIdentity());assertNull(n.playing());
        assertEquals(ChannelNavigation.ALL,n.playbackGroup());
    }
    @Test public void startupFallsBackToLastLiveWhenSavedFocusIsHidden(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel b=row("b","1","News"),c=row("b","2","News");
        StoredChannel hidden=new StoredChannel(2,"b","hidden",b.channel,new ChannelPreferences(false,true,null,null,null),b.sourceType);
        n.replace(Arrays.asList(b,c,hidden),sources());
        n.restoreBrowsing(ChannelNavigation.sourceGroup("b"),ChannelNavigation.identity(hidden),ChannelNavigation.identity(c));
        assertEquals(ChannelNavigation.identity(c),n.focusedIdentity());assertNull(n.playing());
    }
    @Test public void startupRemovedGroupFallsBackToAllAndLastLive(){
        ChannelNavigation n=new ChannelNavigation();StoredChannel a=row("a","1","News"),c=row("b","2","News");
        n.replace(Arrays.asList(a,c),sources());
        n.restoreBrowsing(ChannelNavigation.sourceGroup("gone"),"missing",ChannelNavigation.identity(c));
        assertEquals(ChannelNavigation.ALL,n.browsingGroup());assertEquals(ChannelNavigation.identity(c),n.focusedIdentity());
    }
    @Test public void startupTransientGroupsRestoreToAllWithoutPlayback(){
        StoredChannel a=row("a","1","News"),b=row("b","1","News");
        for(String group:Arrays.asList(ChannelNavigation.SEARCH,ChannelNavigation.HISTORY)){
            ChannelNavigation n=new ChannelNavigation();n.replace(Arrays.asList(a,b),sources());
            n.restoreBrowsing(group,ChannelNavigation.identity(b),null);
            assertEquals(ChannelNavigation.ALL,n.browsingGroup());assertEquals(ChannelNavigation.identity(b),n.focusedIdentity());assertNull(n.playing());
        }
    }
    @Test public void startupEmptyCatalogueHasNoFocusAndNoPlayback(){
        ChannelNavigation n=new ChannelNavigation();n.replace(Collections.emptyList(),sources());
        n.restoreBrowsing(ChannelNavigation.sourceGroup("gone"),"missing","missing");
        assertEquals(-1,n.focusedIndex());assertNull(n.focusedIdentity());assertNull(n.playing());
    }
    @Test public void startupDoesNotChangeExistingGroupToReachLastLive(){
        ChannelNavigation n=new ChannelNavigation();
        StoredChannel a=row("a","1","News"),b=row("b","1","News");
        n.replace(Arrays.asList(a,b),sources());
        String group=ChannelNavigation.sourceGroup("b");
        n.restoreBrowsing(group,ChannelNavigation.identity(a),ChannelNavigation.identity(a));
        assertEquals(group,n.browsingGroup());assertEquals(ChannelNavigation.identity(b),n.focusedIdentity());assertNull(n.playing());
    }
}
