package app.lunatv.player.ui;

import app.lunatv.player.model.StoredChannel;
import app.lunatv.player.model.StoredSource;
import app.lunatv.player.model.HistoryEntry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Main-thread catalogue navigation shared by the guide and future player drawer.
 * Browsing and playback scope are independent; identity never depends on display text or row index.
 */
public final class ChannelNavigation {
    public static final String ALL="all",FAVORITES="favorites",SEARCH="search",HISTORY="history";
    public static final class Group {
        public final String id,sourceId,name,sourceName;
        public final boolean entireSource;
        public final int count;
        Group(String id,String sourceId,String name,String sourceName,boolean entireSource,int count){
            this.id=id;this.sourceId=sourceId;this.name=name;this.sourceName=sourceName;this.entireSource=entireSource;this.count=count;
        }
    }
    private static final class Bucket {
        final String id,source,name,sourceName;
        final boolean entire;
        final List<StoredChannel> rows=new ArrayList<>();
        Bucket(String id,String source,String name,String sourceName,boolean entire){this.id=id;this.source=source;this.name=name;this.sourceName=sourceName;this.entire=entire;}
        Group info(){return new Group(id,source,name,sourceName,entire,rows.size());}
    }
    private final Map<String,Bucket> buckets=new LinkedHashMap<>();
    private final Map<String,String> focus=new LinkedHashMap<>();
    private final Map<String,StoredChannel> catalogue=new LinkedHashMap<>();
    private String browsing=ALL,playbackGroup=ALL,playing,query="";
    private List<HistoryEntry> history=Collections.emptyList();
    private List<String> historyZapOrder=Collections.emptyList();
    public ChannelNavigation(){buckets.put(ALL,new Bucket(ALL,null,"","",false));buckets.put(FAVORITES,new Bucket(FAVORITES,null,"","",false));buckets.put(HISTORY,new Bucket(HISTORY,null,"","",false));}
    public static String identity(StoredChannel row){return row==null?null:row.sourceId.length()+":"+row.sourceId+row.key;}
    public static String sourceGroup(String source){return "source:"+source.length()+":"+source;}
    public static String categoryGroup(String source,String name){return "category:"+source.length()+":"+source+name;}
    private static String displayGroup(StoredChannel row){return row.preferences.customGroup==null?row.channel.group:row.preferences.customGroup;}
    public void replace(List<StoredChannel> channels,List<StoredSource> sources){
        Map<String,String> labels=new LinkedHashMap<>();
        for(StoredSource s:sources)labels.put(s.id,s.name.trim().isEmpty()?s.type.name():s.name);
        buckets.clear();catalogue.clear();
        Bucket all=new Bucket(ALL,null,"","",false);buckets.put(ALL,all);
        Bucket favorites=new Bucket(FAVORITES,null,"","",false);buckets.put(FAVORITES,favorites);
        buckets.put(HISTORY,new Bucket(HISTORY,null,"","",false));
        Map<String,Bucket> sourceBuckets=new LinkedHashMap<>();
        Map<String,Map<String,Bucket>> categories=new LinkedHashMap<>();
        for(StoredChannel row:channels){
            if(row.preferences.hidden)continue;
            String key=identity(row);
            if(catalogue.putIfAbsent(key,row)!=null)continue;
            all.rows.add(row);if(row.preferences.favorite)favorites.rows.add(row);
            String label=labels.get(row.sourceId);if(label==null)label=row.sourceType.name();
            final String sourceLabel=label;
            Bucket source=sourceBuckets.computeIfAbsent(row.sourceId,id->new Bucket(sourceGroup(id),id,sourceLabel,sourceLabel,true));
            source.rows.add(row);
            String category=displayGroup(row);if(category==null)category="";
            final String name=category;
            Bucket group=categories.computeIfAbsent(row.sourceId,id->new LinkedHashMap<>())
                .computeIfAbsent(name,n->new Bucket(categoryGroup(row.sourceId,n),row.sourceId,n,sourceLabel,false));
            group.rows.add(row);
        }
        rebuildHistory();rebuildSearch();
        // Keep the provider/database order, not alphabetical order or localized names.
        for(Bucket source:sourceBuckets.values()){
            buckets.put(source.id,source);
            for(Bucket category:categories.get(source.source).values())buckets.put(category.id,category);
        }
        focus.keySet().retainAll(buckets.keySet());
        if(!buckets.containsKey(browsing))browsing=ALL;
        if(!buckets.containsKey(playbackGroup))playbackGroup=ALL;
        if(playing!=null&&!catalogue.containsKey(playing)){playing=null;playbackGroup=ALL;}
        if(playing!=null&&indexOf(buckets.get(playbackGroup).rows,playing)<0)playbackGroup=ALL;
    }
    public void setHistory(List<HistoryEntry> entries){
        history=new ArrayList<>(entries);rebuildHistory();
        if(HISTORY.equals(playbackGroup)&&(playing==null||indexOf(inGroup(HISTORY),playing)<0)){
            playbackGroup=ALL;historyZapOrder=Collections.emptyList();
        }
    }
    private void rebuildHistory(){
        Bucket bucket=buckets.get(HISTORY);bucket.rows.clear();
        java.util.Set<String> used=new java.util.HashSet<>();
        for(HistoryEntry entry:history){
            String key=entry.sourceId.length()+":"+entry.sourceId+entry.channelKey;
            StoredChannel row=catalogue.get(key);
            if(row!=null&&used.add(key))bucket.rows.add(row);
        }
    }
    private List<StoredChannel> zapRows(){
        if(!HISTORY.equals(playbackGroup))return inGroup(playbackGroup);
        // Keep the order captured on explicit selection: MRU updates must not cause two-channel oscillation.
        List<StoredChannel> result=new ArrayList<>();
        for(String key:historyZapOrder){
            StoredChannel row=catalogue.get(key);
            if(row!=null&&indexOf(inGroup(HISTORY),key)>=0)result.add(row);
        }
        return result;
    }
    public String searchQuery(){return query;}
    private static String normalize(String value){
        return value==null?"":value.trim().replaceAll("\\s+"," ").toLowerCase(java.util.Locale.ROOT);
    }
    private void rebuildSearch(){
        buckets.remove(SEARCH);
        if(query.isEmpty())return;
        Bucket result=new Bucket(SEARCH,null,"","",false);
        String needle=normalize(query);
        for(StoredChannel row:buckets.get(ALL).rows){
            String name=row.preferences.customName==null?row.channel.name:row.preferences.customName;
            if(normalize(name).contains(needle)||normalize(row.channel.number).contains(needle))result.rows.add(row);
        }
        buckets.put(SEARCH,result);
    }
    /** Search is a temporary group. Clearing or replacing it cannot stop the active stream. */
    public void search(String text){
        String next=text==null?"":text.trim();
        if(next.length()>200)throw new IllegalArgumentException("Search query too long");
        if(!next.equals(query))focus.remove(SEARCH);
        query=next;rebuildSearch();
        if(!hasGroup(playbackGroup)||(playing!=null&&indexOf(inGroup(playbackGroup),playing)<0))playbackGroup=ALL;
        browsing=query.isEmpty()?ALL:SEARCH;
    }
    public List<Group> groups(){
        List<Group> result=new ArrayList<>();
        for(Bucket b:buckets.values())result.add(b.info());
        return Collections.unmodifiableList(result);
    }
    public String browsingGroup(){return browsing;}
    public String playbackGroup(){return playbackGroup;}
    public int groupIndex(){
        int i=0;for(String id:buckets.keySet()){if(id.equals(browsing))return i;i++;}return 0;
    }
    public boolean hasGroup(String id){return buckets.containsKey(id);}
    public List<StoredChannel> inGroup(String id){
        Bucket bucket=buckets.get(id);
        return bucket==null?Collections.emptyList():Collections.unmodifiableList(bucket.rows);
    }
    public List<StoredChannel> visible(){return inGroup(browsing);}
    public void browse(String id){browsing=buckets.containsKey(id)?id:ALL;}
    /** Cold startup restores browsing only, never establishes a playback session. */
    public void restoreBrowsing(String group,String focused,String lastLive){
        if(SEARCH.equals(group)||HISTORY.equals(group))group=ALL;
        browse(group);
        List<StoredChannel> rows=visible();
        int index=indexOf(rows,focused);
        if(index<0)index=indexOf(rows,lastLive);
        focus.remove(browsing);
        if(index>=0)remember(index);
    }
    public String focusedIdentity(){
        int index=focusedIndex();
        return index<0?null:identity(visible().get(index));
    }
    public void remember(int row){
        List<StoredChannel> rows=visible();
        if(row>=0&&row<rows.size())focus.put(browsing,identity(rows.get(row)));
    }
    public int focusedIndex(){
        List<StoredChannel> rows=visible();
        int i=indexOf(rows,focus.get(browsing));
        if(i<0)i=indexOf(rows,playing);
        return i<0?(rows.isEmpty()?-1:0):i;
    }
    public int playingIndex(){return indexOf(visible(),playing);}
    public StoredChannel playing(){return catalogue.get(playing);}
    /** Explicit selection starts a playback session scoped to the current browsing group. */
    public void select(StoredChannel row){
        selectInGroup(row,browsing);
    }
    /** Drawer selection changes playback scope without changing the guide's browsing group. */
    public boolean selectInGroup(StoredChannel row,String group){
        String key=identity(row);if(key==null||!catalogue.containsKey(key))return false;
        if(!hasGroup(group)||indexOf(inGroup(group),key)<0)return false;
        playbackGroup=group;playing=key;
        if(HISTORY.equals(group)){
            List<String> order=new ArrayList<>();
            for(StoredChannel item:inGroup(group))order.add(identity(item));
            historyZapOrder=order;
        }else historyZapOrder=Collections.emptyList();
        return true;
    }
    /** Explicit Live entry from another screen; preserve guide browsing and use its scope if eligible. */
    public StoredChannel selectExternal(String sourceId,String channelKey){
        if(sourceId==null||channelKey==null)return null;
        StoredChannel row=catalogue.get(sourceId.length()+":"+sourceId+channelKey);
        if(row==null)return null;
        return selectInGroup(row,browsing)||selectInGroup(row,ALL)?row:null;
    }
    public StoredChannel adjacent(int delta){
        if(delta!=1&&delta!=-1)throw new IllegalArgumentException("Invalid channel direction");
        List<StoredChannel> rows=zapRows();
        if(rows.isEmpty())return null;
        int i=indexOf(rows,playing);
        int next=i<0?(delta>0?0:rows.size()-1):Math.floorMod(i+delta,rows.size());
        return rows.get(next);
    }
    public void zapped(StoredChannel row){
        String key=identity(row);
        if(key!=null&&indexOf(buckets.get(playbackGroup).rows,key)>=0)playing=key;
    }
    public int indexInVisible(StoredChannel row){return indexOf(visible(),identity(row));}
    private static int indexOf(List<StoredChannel> rows,String key){
        if(key==null)return -1;
        for(int i=0;i<rows.size();i++)if(Objects.equals(identity(rows.get(i)),key))return i;
        return -1;
    }
}
