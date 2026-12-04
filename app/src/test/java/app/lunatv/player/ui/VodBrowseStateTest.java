package app.lunatv.player.ui;
import app.lunatv.player.model.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class VodBrowseStateTest {
    @Test public void seriesBackRestoresRootFiltersAndPage(){
        VodBrowseState s=new VodBrowseState();s.source("a");s.kind(MediaEntry.Kind.SERIES);
        s.category("category",null);s.search("show");s.filter(VodBrowseState.Filter.FAVORITES);s.page(30);
        s.enter(new StoredMedia("a",new MediaEntry(MediaEntry.Kind.SERIES,"id","Show","","","","","","",0,0),true,false,0,0,0));
        assertEquals(MediaEntry.Kind.EPISODE,s.query().kind);assertEquals("id",s.query().parent);
        s.category(null,2);assertEquals(Integer.valueOf(2),s.query().season);
        assertTrue(s.back());assertEquals("id",s.restoreId());assertEquals(30,s.query().offset);
        assertEquals("category",s.query().category);assertEquals("show",s.query().search);
        assertEquals(VodBrowseState.Filter.FAVORITES,s.query().filter);assertFalse(s.back());
    }
    @Test public void sourceAndKindResetFiltersAndPage(){
        VodBrowseState s=new VodBrowseState();s.source("a");s.search("query");s.page(60);
        s.kind(MediaEntry.Kind.SERIES);assertEquals("",s.query().search);assertEquals(0,s.query().offset);
        s.source("b");assertEquals("b",s.query().source);assertEquals(MediaEntry.Kind.SERIES,s.query().kind);
        assertThrows(IllegalArgumentException.class,()->s.kind(MediaEntry.Kind.EPISODE));
    }
    private static StoredMedia row(String source,MediaEntry.Kind kind,String parent,String id){return new StoredMedia(source,new MediaEntry(kind,id,id,"","","","","",parent,1,1),false,false,0,0,0);}
    @Test public void bookmarkIsScopedToSourceKindAndSeries(){VodBrowseState s=new VodBrowseState();s.source("a");s.focus(row("a",MediaEntry.Kind.MOVIE,"","m"));assertEquals("m",s.focusedId());s.focus(row("b",MediaEntry.Kind.MOVIE,"","other"));assertEquals("m",s.focusedId());s.focus(row("a",MediaEntry.Kind.SERIES,"","other"));assertEquals("m",s.focusedId());s.kind(MediaEntry.Kind.SERIES);s.enter(row("a",MediaEntry.Kind.SERIES,"","show"));s.focus(row("a",MediaEntry.Kind.EPISODE,"other","e"));assertNull(s.focusedId());s.focus(row("a",MediaEntry.Kind.EPISODE,"show","e"));assertEquals("e",s.focusedId());}
    @Test public void savedSeriesRestoresBothQueriesAndBackTarget(){VodBrowseState s=new VodBrowseState();s.source("a");s.kind(MediaEntry.Kind.SERIES);s.search("Root");s.page(30);s.enter(row("a",MediaEntry.Kind.SERIES,"","show"));s.category(null,2);s.page(30);s.focus(row("a",MediaEntry.Kind.EPISODE,"show","ep"));VodBrowseState copy=new VodBrowseState();assertTrue(copy.restore(s.save()));assertEquals("ep",copy.focusedId());assertEquals(Integer.valueOf(2),copy.query().season);assertTrue(copy.back());assertEquals("show",copy.focusedId());assertEquals("Root",copy.query().search);assertEquals(30,copy.query().offset);}
    @Test public void newQueryClearsBookmarkAndInvalidRestoreLeavesCurrentState(){VodBrowseState s=new VodBrowseState();s.source("a");s.focus(row("a",MediaEntry.Kind.MOVIE,"","m"));s.search("query");assertNull(s.focusedId());VodBrowseState.Query before=s.query();VodBrowseState.Query invalid=new VodBrowseState.Query("b",MediaEntry.Kind.EPISODE,"show",null,null,"",VodBrowseState.Filter.ALL,0);assertFalse(s.restore(new VodBrowseState.Saved(invalid,null,"Show","ep")));assertSame(before,s.query());assertEquals("a",s.query().source);}
    @Test public void changedSourceDropsSeriesReturnAndOldBookmark(){VodBrowseState s=new VodBrowseState();s.source("a");s.kind(MediaEntry.Kind.SERIES);s.enter(row("a",MediaEntry.Kind.SERIES,"","show"));s.focus(row("a",MediaEntry.Kind.EPISODE,"show","ep"));s.source("b");assertFalse(s.back());assertNull(s.focusedId());assertEquals(MediaEntry.Kind.SERIES,s.query().kind);assertEquals(0,s.query().offset);}
}
