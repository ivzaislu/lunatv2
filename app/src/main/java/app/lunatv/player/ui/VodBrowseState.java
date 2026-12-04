package app.lunatv.player.ui;

import app.lunatv.player.model.MediaEntry;
import app.lunatv.player.model.StoredMedia;
import java.util.Objects;

/** Session-local browsing state: root selection is restored after leaving a series. */
final class VodBrowseState {
    static final int PAGE=30;
    enum Filter {ALL,FAVORITES,HISTORY}
    static final class Query {
        final String source,parent,category,search;
        final MediaEntry.Kind kind;
        final Integer season;
        final Filter filter;
        final int offset;
        Query(String source,MediaEntry.Kind kind,String parent,String category,Integer season,String search,Filter filter,int offset){
            this.source=source;this.kind=kind;this.parent=parent;this.category=category;this.season=season;this.search=search;this.filter=filter;this.offset=offset;
        }
    }
    private Query query=new Query(null,MediaEntry.Kind.MOVIE,"",null,null,"",Filter.ALL,0);
    private Query root;
    private String seriesTitle="",restoreId;
    Query query(){return query;}
    String seriesTitle(){return seriesTitle;}
    String restoreId(){return restoreId;}
    void clearRestore(){restoreId=null;}
    void source(String source){root=null;seriesTitle="";restoreId=null;query=new Query(source,query.kind==MediaEntry.Kind.EPISODE?MediaEntry.Kind.SERIES:query.kind,"",null,null,"",Filter.ALL,0);}
    void kind(MediaEntry.Kind kind){
        if(kind==MediaEntry.Kind.EPISODE)throw new IllegalArgumentException("Root kind required");
        root=null;seriesTitle="";restoreId=null;query=new Query(query.source,kind,"",null,null,"",Filter.ALL,0);
    }
    void enter(StoredMedia row){
        if(query.kind!=MediaEntry.Kind.SERIES||row.entry.kind!=MediaEntry.Kind.SERIES||!Objects.equals(query.source,row.sourceId))throw new IllegalArgumentException("Invalid series");
        root=query;seriesTitle=row.entry.name;restoreId=null;
        query=new Query(query.source,MediaEntry.Kind.EPISODE,row.entry.id,null,null,"",Filter.ALL,0);
    }
    boolean back(){
        if(root==null)return false;
        restoreId=query.parent;query=root;root=null;seriesTitle="";return true;
    }
    void category(String category,Integer season){change(category,season,query.search,query.filter,0);}
    void search(String search){change(query.category,query.season,search==null?"":search.trim(),query.filter,0);}
    void filter(Filter filter){change(query.category,query.season,query.search,filter,0);}
    void page(int offset){change(query.category,query.season,query.search,query.filter,Math.max(0,offset));}
    private void change(String category,Integer season,String search,Filter filter,int offset){
        restoreId=null;query=new Query(query.source,query.kind,query.parent,category,season,search,filter,offset);
    }
}
