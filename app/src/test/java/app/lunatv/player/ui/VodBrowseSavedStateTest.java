package app.lunatv.player.ui;
import android.os.Bundle;
import app.lunatv.player.model.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class VodBrowseSavedStateTest {
    @Test public void bundleRestoresFiltersPageAndFocusedIdentity(){VodBrowseState state=new VodBrowseState();state.source("source");state.category("category",null);state.search("Movie");state.filter(VodBrowseState.Filter.FAVORITES);state.page(30);state.focus(new StoredMedia("source",new MediaEntry(MediaEntry.Kind.MOVIE,"35","Movie","","","","","","",0,0),true,false,0,0,0));Bundle saved=VodBrowseSavedState.write(state);VodBrowseState copy=new VodBrowseState();assertTrue(VodBrowseSavedState.restore(copy,saved));assertEquals("35",copy.focusedId());assertEquals("category",copy.query().category);assertEquals("Movie",copy.query().search);assertEquals(30,copy.query().offset);assertEquals(VodBrowseState.Filter.FAVORITES,copy.query().filter);assertFalse(saved.containsKey("url"));assertFalse(saved.containsKey("command"));}
    @Test public void corruptVersionAndIncompleteQueryAreIgnored(){VodBrowseState state=new VodBrowseState();state.source("keep");Bundle saved=VodBrowseSavedState.write(state);saved.putInt("version",99);assertFalse(VodBrowseSavedState.restore(state,saved));assertEquals("keep",state.query().source);saved.putInt("version",1);saved.getBundle("query").remove("kind");assertFalse(VodBrowseSavedState.restore(state,saved));assertEquals("keep",state.query().source);}
    @Test public void invalidOffsetAndWrongSeriesOwnerDoNotPartiallyRestore(){VodBrowseState s=new VodBrowseState();s.source("a");Bundle saved=VodBrowseSavedState.write(s);saved.getBundle("query").putInt("offset",-1);assertFalse(VodBrowseSavedState.restore(s,saved));assertEquals(0,s.query().offset);s.kind(MediaEntry.Kind.SERIES);s.enter(new StoredMedia("a",new MediaEntry(MediaEntry.Kind.SERIES,"show","Show","","","","","","",0,0),false,false,0,0,0));saved=VodBrowseSavedState.write(s);saved.getBundle("root").putString("source","other");assertFalse(VodBrowseSavedState.restore(new VodBrowseState(),saved));}
}
