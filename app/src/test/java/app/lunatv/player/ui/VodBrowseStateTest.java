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
}
