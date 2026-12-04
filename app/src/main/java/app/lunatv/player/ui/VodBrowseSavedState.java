package app.lunatv.player.ui;
import android.os.Bundle;
import app.lunatv.player.model.MediaEntry;
/** UI state only: stable catalogue identities/filters, never provider commands, URLs or player grants. */
final class VodBrowseSavedState {
    private VodBrowseSavedState(){}
    static Bundle write(VodBrowseState state){VodBrowseState.Saved saved=state.save();Bundle out=new Bundle();out.putInt("version",1);out.putBundle("query",query(saved.query));if(saved.root!=null)out.putBundle("root",query(saved.root));out.putString("title",saved.title);out.putString("focused",saved.focused);return out;}
    private static Bundle query(VodBrowseState.Query q){Bundle out=new Bundle();out.putString("source",q.source);out.putString("kind",q.kind.name());out.putString("parent",q.parent);out.putString("category",q.category);if(q.season!=null)out.putInt("season",q.season);out.putString("search",q.search);out.putString("filter",q.filter.name());out.putInt("offset",q.offset);return out;}
    private static VodBrowseState.Query read(Bundle in){if(in==null)throw new IllegalArgumentException();return new VodBrowseState.Query(in.getString("source"),MediaEntry.Kind.valueOf(in.getString("kind")),in.getString("parent"),in.getString("category"),in.containsKey("season")?in.getInt("season"):null,in.getString("search"),VodBrowseState.Filter.valueOf(in.getString("filter")),in.getInt("offset",-1));}
    static boolean restore(VodBrowseState state,Bundle in){if(in==null)return false;try{if(in.getInt("version")!=1)return false;return state.restore(new VodBrowseState.Saved(read(in.getBundle("query")),in.containsKey("root")?read(in.getBundle("root")):null,in.getString("title"),in.getString("focused")));}catch(RuntimeException malformed){return false;}}
}
