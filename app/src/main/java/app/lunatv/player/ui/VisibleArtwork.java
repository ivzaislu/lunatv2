package app.lunatv.player.ui;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Main-thread set of images for currently visible rows. Leaves no outstanding offscreen requests. */
final class VisibleArtwork {
    static final int LIMIT=24;
    private static final class Entry {
        Bitmap bitmap;
        ProgrammeArtwork loader;
    }
    private final Map<String,Entry> entries=new LinkedHashMap<>();
    private final Runnable changed;
    private final int maxEdge;
    private java.util.function.Function<String,String> resolver=value->value;
    void channelSource(app.lunatv.player.data.SourceService source){clear();resolver=value->app.lunatv.player.data.ChannelLogoRef.parse(value)==null?value:source.channelLogo(value);}
    VisibleArtwork(Runnable changed){this(changed,ArtworkPolicy.LOGO_EDGE);}
    VisibleArtwork(Runnable changed,int maxEdge){this.changed=changed;this.maxEdge=maxEdge;}
    static Set<String> wanted(List<String> urls,int first,int count){
        Set<String> result=new LinkedHashSet<>();
        if(first<0||count<=0||first>=urls.size())return result;
        int end=first+Math.min(Math.min(count,LIMIT),urls.size()-first);
        for(int i=first;i<end;i++){
            String url=urls.get(i);if(ArtworkPolicy.url(url)!=null||app.lunatv.player.data.ChannelLogoRef.parse(url)!=null)result.add(url);
        }
        return result;
    }
    void update(List<String> urls,int first,int count){
        Set<String> wanted=wanted(urls,first,count);
        for(String key:new ArrayList<>(entries.keySet())){
            if(!wanted.contains(key)){Entry old=entries.remove(key);old.loader.clear();}
        }
        for(String key:wanted){
            if(entries.containsKey(key))continue;
            Entry entry=new Entry();
            entry.loader=new ProgrammeArtwork(bitmap->{
                entry.bitmap=bitmap;
                if(bitmap!=null&&entries.get(key)==entry)changed.run();
            },maxEdge,resolver);
            entries.put(key,entry);entry.loader.show(key);
        }
    }
    Bitmap get(String url){Entry entry=entries.get(url);return entry==null?null:entry.bitmap;}
    void clear(){
        List<Entry> previous=new ArrayList<>(entries.values());entries.clear();
        for(Entry entry:previous)entry.loader.clear();
    }
}
