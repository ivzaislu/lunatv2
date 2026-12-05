package app.lunatv.player.data;

import app.lunatv.player.model.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import okhttp3.HttpUrl;

/** Blocking VOD facade shared by UI and future local web service.
 * Xtream catalogues and M3U/Stalker movies. All network and database calls belong on an IO worker.
 */
public final class VodService {
    private static final int MAX_ITEMS=100000,MAX_CATEGORIES=10000;
    private final ChannelDb db;
    private final VodStore store;
    private final SourceService sources;
    public VodService(ChannelDb db){this(db,new SourceService(db));}
    public VodService(ChannelDb db,SourceService sources){this.db=db;this.sources=sources;store=db.vod();}
    public List<StoredSource> sources(){
        List<StoredSource> out=new ArrayList<>();
        for(StoredSource s:db.sources())if(s.enabled)out.add(s);
        return Collections.unmodifiableList(out);
    }
    private SourceConfiguration configuration(String source)throws SourceException{
        interrupted();
        boolean active=false;
        for(StoredSource s:sources())if(s.id.equals(source)){active=true;break;}
        if(!active)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        try{
            SourceConfiguration config=db.configuration(source);
            if(config==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
            return config;
        }catch(IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
    }
    public SourceConfiguration connection(String source)throws SourceException{return configuration(source);}
    public void saveProgressVerified(SourceConfiguration expected,StoredMedia row,long position,long duration,boolean completed,long viewedAt)throws SourceException{
        if(expected==null||!expected.source.id.equals(row.sourceId))throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        android.database.sqlite.SQLiteDatabase database=db.getWritableDatabase();database.beginTransaction();
        try{
            if(!SourceService.sameConnection(expected,configuration(row.sourceId)))throw new SourceException(SourceException.Kind.CANCELLED);
            StoredMedia latest=item(row.sourceId,row.entry.kind,row.entry.seriesId,row.entry.id);
            if(latest==null||!row.entry.url.equals(latest.entry.url)||!row.entry.command.equals(latest.entry.command))throw new SourceException(SourceException.Kind.CANCELLED);
            store.saveProgress(row.sourceId,row.entry.kind,row.entry.seriesId,row.entry.id,position,duration,completed,viewedAt);
            database.setTransactionSuccessful();
        }catch(RuntimeException ex){throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
        finally{database.endTransaction();}
    }
    private static XtreamClient client(SourceConfiguration config)throws SourceException{
        try{return new XtreamClient(config.username,config.password,XtreamClient.Format.valueOf(config.outputFormat));}
        catch(IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
    }
    private static void interrupted()throws SourceException{
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
    }
    public int refresh(String source,MediaEntry.Kind kind)throws SourceException{
        if(kind!=MediaEntry.Kind.MOVIE&&kind!=MediaEntry.Kind.SERIES)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        SourceConfiguration config=configuration(source);
        if(config.source.type==IptvSource.Type.VPORTAL){
            VPortalClient.Catalogue catalogue=new VPortalClient(config).catalogue();
            List<MediaEntry> entries=kind==MediaEntry.Kind.MOVIE?catalogue.movies:catalogue.series;
            commit(config,kind,"",catalogue.categories,entries);return entries.size();
        }
        if(config.source.type!=IptvSource.Type.XTREAM){
            List<MediaEntry> entries;List<ProviderCategory> categories;
            if(config.source.type==IptvSource.Type.M3U){Playlist playlist=new PlaylistClient().fetch(config.source);entries=kind==MediaEntry.Kind.MOVIE?M3uVod.movies(playlist):M3uVod.series(playlist);categories=M3uVod.categories(entries);}
            else return refreshStalker(config,kind);
            commit(config,kind,"",categories,entries);return entries.size();
        }
        XtreamClient client=client(config);
        List<ProviderCategory> categories=kind==MediaEntry.Kind.MOVIE?client.movieCategories(config.source):client.seriesCategories(config.source);
        interrupted();
        List<MediaEntry> entries=kind==MediaEntry.Kind.MOVIE?client.movies(config.source):client.series(config.source);
        commit(config,kind,"",categories,entries);return entries.size();
    }
    int refreshStalker(SourceConfiguration config,MediaEntry.Kind kind)throws SourceException{
        if(config.source.type!=IptvSource.Type.STALKER||(kind!=MediaEntry.Kind.MOVIE&&kind!=MediaEntry.Kind.SERIES)||
            !SourceService.sameConnection(config,configuration(config.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
        String tag=Integer.toHexString(config.source.id.hashCode());
        long start=System.nanoTime();StalkerClient.diagnostic(false,"source="+tag+" kind="+kind+" stage=refresh start");
        try{
            StalkerMedia media=fetchStalker(config,kind,store.categories(config.source.id,kind));
            saveStalker(config,media);
            if(media.failure!=null){StalkerClient.diagnostic(true,"source="+tag+" kind="+kind+" merged="+media.entries.size()+" complete=false");throw media.failure;}
            List<ProviderCategory> categories=media.categories;List<MediaEntry> entries=media.entries;
            StalkerClient.diagnostic(false,"source="+tag+" kind="+kind+" result=ok categories="+categories.size()+" saved="+entries.size()+" ms="+((System.nanoTime()-start)/1000000));
            return entries.size();
        }catch(SourceException failure){
            StalkerClient.diagnostic(true,"source="+tag+" kind="+kind+" result="+failure.kind+" http="+failure.status+" ms="+((System.nanoTime()-start)/1000000));
            throw failure;
        }catch(RuntimeException failure){
            StalkerClient.diagnostic(true,"source="+tag+" kind="+kind+" result=LOCAL_STORAGE ms="+((System.nanoTime()-start)/1000000));
            throw failure;
        }
    }
    static final class StalkerMedia {
        final MediaEntry.Kind kind;final List<ProviderCategory> categories;final List<MediaEntry> entries;final SourceException failure;
        StalkerMedia(MediaEntry.Kind kind,List<ProviderCategory> categories,List<MediaEntry> entries,SourceException failure){this.kind=kind;this.categories=categories;this.entries=entries;this.failure=failure;}
    }
    StalkerMedia fetchStalker(SourceConfiguration config,MediaEntry.Kind kind,List<ProviderCategory> cached)throws SourceException{
        interrupted();CatalogueProgress.publish(kind==MediaEntry.Kind.SERIES?CatalogueProgress.Stage.SERIES:CatalogueProgress.Stage.MOVIE,0,-1);StalkerClient portal=sources.portal(config);List<ProviderCategory> categories;
        try{categories=kind==MediaEntry.Kind.MOVIE?portal.movieCategories(config.source):portal.seriesCategories(config.source);}
        catch(SourceException failure){
            if(!StalkerCataloguePolicy.categoryFallback(failure))throw failure;
            StalkerClient.diagnostic(true,"source="+Integer.toHexString(config.source.id.hashCode())+" kind="+kind+" categories="+failure.kind+" http="+failure.status);
            categories=cached;
        }
        java.util.Map<String,MediaEntry> verified=new java.util.LinkedHashMap<>();
        try{
            List<MediaEntry> entries=portal.importMedia(config.source,kind==MediaEntry.Kind.SERIES,categories,verified);
            if(entries.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
            return new StalkerMedia(kind,categories,entries,null);
        }catch(SourceException failure){
            if(verified.isEmpty()||!portal.authenticated()||!SourceService.mayKeepVerified(failure))throw failure;
            return new StalkerMedia(kind,categories,new java.util.ArrayList<>(verified.values()),failure);
        }
    }
    void saveStalker(SourceConfiguration config,StalkerMedia media)throws SourceException{CatalogueProgress.publish(CatalogueProgress.Stage.SAVING,media.entries.size(),-1);commit(config,media.kind,"",media.categories,media.entries,media.failure!=null);}
    public List<VPortalClient.Section> portalSections(String source)throws SourceException{
        SourceConfiguration config=configuration(source);
        if(config.source.type!=IptvSource.Type.VPORTAL)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        List<VPortalClient.Section> sections=new VPortalClient(config).sections();
        if(!SourceService.sameConnection(config,configuration(source)))throw new SourceException(SourceException.Kind.CANCELLED);
        return sections;
    }
    public final class SectionSession {
        private final SourceConfiguration config;private final MediaEntry.Kind kind;private final String section;
        private final StoredMedia series;private boolean authoritative=true,finished;private VodStore.Snapshot snapshot;
        private final VPortalClient.SectionCursor cursor;private final List<String> ids=new ArrayList<>();private final java.util.Set<String> selectedIds=new java.util.HashSet<>();private boolean failed;
        private SectionSession(SourceConfiguration config,MediaEntry.Kind kind,String section,VPortalClient.SectionCursor cursor){this(config,kind,section,cursor,null);}
        private SectionSession(SourceConfiguration config,MediaEntry.Kind kind,String section,VPortalClient.SectionCursor cursor,StoredMedia series){this.series=series;this.config=config;this.kind=kind;this.section=section;this.cursor=cursor;}
        private java.util.Map<String,String> aliases;
        private java.util.Set<String> cachedIds;
        private java.util.Set<String> cachedCategories;
        private String providerId(MediaEntry e){
            String fid=e.metadata.get("provider_id");if(fid!=null&&!fid.isEmpty())return fid;
            try{org.json.JSONObject command=new org.json.JSONObject(e.command);org.json.JSONObject request=command.optJSONObject("request");return (request==null?command:request).optString("fid","");}
            catch(org.json.JSONException ex){return "";}
        }
        private List<MediaEntry> align(List<MediaEntry> entries)throws SourceException{
            if(aliases==null){
                aliases=new java.util.HashMap<>();cachedIds=new java.util.HashSet<>();cachedCategories=new java.util.HashSet<>();
                for(int offset=0;offset<MAX_ITEMS;offset+=500){
                    interrupted();List<StoredMedia> batch=store.list(config.source.id,kind,"",null,"",false,false,500,offset);
                    for(StoredMedia row:batch){cachedIds.add(row.entry.id);cachedCategories.add(row.entry.categoryId);String fid=providerId(row.entry);if(!fid.isEmpty())aliases.putIfAbsent(fid,row.entry.id);}
                    if(batch.size()<500)break;
                }
            }
            java.util.Map<String,MediaEntry> out=new java.util.LinkedHashMap<>();
            for(MediaEntry e:entries){
                interrupted();String fid=providerId(e),oldId=fid.isEmpty()?null:aliases.get(fid);
                if(oldId==null&&!fid.isEmpty())for(String category:cachedCategories){String id=ChannelIdentity.digest(category+"/id:"+fid);if(cachedIds.contains(id)){oldId=id;break;}}
                MediaEntry base=oldId==null?null:out.get(oldId);
                if(base==null&&oldId!=null){StoredMedia old=store.item(config.source.id,kind,"",oldId);if(old!=null)base=old.entry;}
                if(base!=null){
                    java.util.Map<String,String> meta=new java.util.LinkedHashMap<>(base.metadata);meta.putAll(e.metadata);
                    e=new MediaEntry(e.kind,base.id,e.name,base.categoryId,e.poster.isEmpty()?base.poster:e.poster,e.plot.isEmpty()?base.plot:e.plot,e.extension,e.url,e.seriesId,e.season,e.episode,e.command,e.headers,meta);
                }
                out.put(e.id,e);if(!fid.isEmpty())aliases.put(fid,e.id);
            }
            return new ArrayList<>(out.values());
        }
        public boolean matches(String source,MediaEntry.Kind kind,String section){return !failed&&config.source.id.equals(source)&&this.kind==kind&&this.section.equals(section);}
        public Slice page(int offset,int limit)throws SourceException{
            if(offset<0||limit<1||limit>500||failed)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
            try{
                if(!SourceService.sameConnection(config,configuration(config.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
                if(series!=null){
                    StoredMedia current=store.item(config.source.id,MediaEntry.Kind.SERIES,"",series.entry.id);
                    if(current==null||!current.entry.command.equals(series.entry.command))throw new SourceException(SourceException.Kind.CANCELLED);
                }
                if(authoritative&&snapshot==null)snapshot=store.snapshot(config,kind,section,series);
                int requests=0;
                while(ids.size()<offset+limit&&cursor.hasMore()&&requests++<4){
                    VPortalClient.Catalogue batch=cursor.next();List<MediaEntry> entries=kind==MediaEntry.Kind.MOVIE?batch.movies:kind==MediaEntry.Kind.SERIES?batch.series:batch.episodes;
                    if(series==null)entries=align(entries);
                    if(series==null)store.mergeSectionVerified(config,kind,section,batch.categories,entries,true);else store.mergeEpisodesVerified(config,series,entries);
                    for(MediaEntry entry:entries)if(selectedIds.add(entry.id))ids.add(entry.id);
                }
                if(authoritative&&!finished&&!cursor.hasMore()){store.finishVerified(snapshot,selectedIds);finished=true;}
                List<StoredMedia> rows=new ArrayList<>();for(int n=offset;n<Math.min(ids.size(),offset+limit);n++){StoredMedia row=store.item(config.source.id,kind,series==null?"":series.entry.id,ids.get(n));if(row!=null)rows.add(row);}
                return new Slice(rows,cursor.hasMore()||ids.size()>offset+limit);
            }catch(SourceException ex){failed=true;throw ex;}
            catch(RuntimeException ex){failed=true;throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
        }
    }
    public static final class Slice {
        public final List<StoredMedia> rows;public final boolean more;
        Slice(List<StoredMedia> rows,boolean more){this.rows=Collections.unmodifiableList(rows);this.more=more;}
    }
    public SectionSession openSection(String source,MediaEntry.Kind kind,String sectionId)throws SourceException{
        if(kind!=MediaEntry.Kind.MOVIE&&kind!=MediaEntry.Kind.SERIES)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        SourceConfiguration config=configuration(source);VPortalClient client=new VPortalClient(config);
        for(VPortalClient.Section section:client.sections())if(section.id.equals(sectionId))return new SectionSession(config,kind,sectionId,client.sectionCursor(section));
        throw new SourceException(SourceException.Kind.INVALID_SOURCE);
    }
    public SectionSession openEpisodes(String source,String parent)throws SourceException{
        SourceConfiguration config=configuration(source);
        if(config.source.type!=IptvSource.Type.VPORTAL)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        StoredMedia series=store.item(source,MediaEntry.Kind.SERIES,"",parent);
        if(series==null||series.entry.command.isEmpty())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        return new SectionSession(config,MediaEntry.Kind.EPISODE,parent,new VPortalClient(config).episodeCursor(series.entry.command,parent),series);
    }
    public static String searchScope(String query){return "search:"+ChannelIdentity.digest(query.trim());}
    public SectionSession openSearch(String source,MediaEntry.Kind kind,String query)throws SourceException{
        if(kind!=MediaEntry.Kind.MOVIE&&kind!=MediaEntry.Kind.SERIES)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        SourceConfiguration config=configuration(source);
        SectionSession session=new SectionSession(config,kind,searchScope(query),new VPortalClient(config).searchCursor(query));session.authoritative=false;return session;
    }
    public int refreshSection(String source,MediaEntry.Kind kind,String sectionId)throws SourceException{
        if(kind!=MediaEntry.Kind.MOVIE&&kind!=MediaEntry.Kind.SERIES)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        SourceConfiguration config=configuration(source);VPortalClient client=new VPortalClient(config);
        VPortalClient.Section section=null;for(VPortalClient.Section s:client.sections())if(s.id.equals(sectionId)){section=s;break;}
        if(section==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        VPortalClient.Catalogue catalogue=client.section(section);
        List<MediaEntry> entries=kind==MediaEntry.Kind.MOVIE?catalogue.movies:catalogue.series;
        if(entries.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
        store.replaceSectionVerified(config,kind,sectionId,catalogue.categories,entries);return entries.size();
    }
    public int refreshLibrary(String source)throws SourceException{
        SourceConfiguration config=configuration(source);
        if(config.source.type!=IptvSource.Type.VPORTAL)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        String tag="source="+Integer.toHexString(config.source.id.hashCode());long start=System.nanoTime();
        VPortalClient.diagnostic(false,tag+" stage=library refresh start");
        try{
            CatalogueProgress.publish(CatalogueProgress.Stage.VPORTAL,0,-1);
            VPortalClient.Catalogue catalogue=new VPortalClient(config).catalogue();
            if(catalogue.movies.isEmpty()&&catalogue.series.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
            interrupted();CatalogueProgress.publish(CatalogueProgress.Stage.SAVING,catalogue.movies.size()+catalogue.series.size(),-1);android.database.sqlite.SQLiteDatabase database=db.getWritableDatabase();database.beginTransaction();
            try{
                if(!catalogue.movies.isEmpty())commit(config,MediaEntry.Kind.MOVIE,"",catalogue.categories,catalogue.movies);
                if(!catalogue.series.isEmpty())commit(config,MediaEntry.Kind.SERIES,"",catalogue.categories,catalogue.series);
                interrupted();database.setTransactionSuccessful();
            }finally{database.endTransaction();}
            VPortalClient.diagnostic(false,tag+" stage=library saved movies="+catalogue.movies.size()+" series="+catalogue.series.size()+" categories="+catalogue.categories.size()+" ms="+((System.nanoTime()-start)/1000000));
            return catalogue.movies.size()+catalogue.series.size();
        }catch(SourceException ex){VPortalClient.diagnostic(true,tag+" stage=library result="+ex.kind+" http="+ex.status);throw ex;}
        catch(RuntimeException ex){VPortalClient.diagnostic(true,tag+" stage=library result=LOCAL_STORAGE");throw ex;}
    }
    public int refreshEpisodes(String source,String series)throws SourceException{
        SourceConfiguration config=configuration(source);
        if(series==null||series.trim().isEmpty()||store.item(source,MediaEntry.Kind.SERIES,"",series)==null)
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        List<MediaEntry> entries;
        switch(config.source.type){
            case M3U:entries=M3uVod.episodes(new PlaylistClient().fetch(config.source),series);break;
            case STALKER:entries=sources.portal(config).episodes(config.source,series);break;
            case VPORTAL:entries=new VPortalClient(config).episodes(store.item(source,MediaEntry.Kind.SERIES,"",series).entry.command,series).episodes;break;
            default:entries=client(config).episodes(config.source,series);
        }
        commit(config,MediaEntry.Kind.EPISODE,series,null,entries);return entries.size();
    }
    private void commit(SourceConfiguration config,MediaEntry.Kind kind,String parent,List<ProviderCategory> categories,List<MediaEntry> entries)throws SourceException{commit(config,kind,parent,categories,entries,false);}
    private void commit(SourceConfiguration config,MediaEntry.Kind kind,String parent,List<ProviderCategory> categories,List<MediaEntry> entries,boolean merge)throws SourceException{
        interrupted();
        if(entries.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
        if(entries.size()>MAX_ITEMS||(categories!=null&&categories.size()>MAX_CATEGORIES))
            throw new SourceException(SourceException.Kind.TOO_LARGE);
        for(MediaEntry e:entries){
            if(e.kind!=MediaEntry.Kind.SERIES&&!((config.source.type==IptvSource.Type.STALKER||config.source.type==IptvSource.Type.VPORTAL)&&!e.command.trim().isEmpty())&&!validUrl(e.url))throw new SourceException(SourceException.Kind.INVALID_RESPONSE);
        }
        try{store.replaceVerified(config,kind,parent,categories,entries,merge);}
        catch(IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
        catch(IllegalStateException ex){throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
    }
    private static boolean validUrl(String value){
        HttpUrl url=value==null?null:HttpUrl.parse(value);
        return url!=null&&url.username().isEmpty()&&url.password().isEmpty();
    }
    public List<ProviderCategory> categories(String source,MediaEntry.Kind kind)throws SourceException{
        configuration(source);return store.categories(source,kind);
    }
    public List<StoredMedia> list(String source,MediaEntry.Kind kind,String parent,String category,String search,boolean favorites,boolean history,int limit,int offset)throws SourceException{
        configuration(source);return store.list(source,kind,parent,category,search,favorites,history,limit,offset);
    }
    public List<Integer> seasons(String source,String series)throws SourceException{
        configuration(source);return store.seasons(source,series);
    }
    public List<StoredMedia> episodes(String source,String series,Integer season,String search,boolean favorites,boolean history,int limit,int offset)throws SourceException{
        configuration(source);return store.episodes(source,series,season,search,favorites,history,limit,offset);
    }
    public StoredMedia item(String source,MediaEntry.Kind kind,String parent,String id)throws SourceException{
        configuration(source);return store.item(source,kind,parent,id);
    }
    public ParentalPolicy.Target parentalTarget(StoredMedia row)throws SourceException{
        StoredMedia series=row.entry.kind==MediaEntry.Kind.EPISODE?item(row.sourceId,MediaEntry.Kind.SERIES,"",row.entry.seriesId):null;
        ParentalPolicy.Target target=ParentalPolicy.Target.media(row.sourceId,row.entry.kind,row.entry.seriesId,row.entry.id);
        return target==null?null:target.age(VodAge.minimum(row.entry,series==null?null:series.entry));
    }
    public StoredMedia playable(String source,MediaEntry.Kind kind,String parent,String id)throws SourceException{
        if(kind!=MediaEntry.Kind.MOVIE&&kind!=MediaEntry.Kind.EPISODE)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        StoredMedia row=item(source,kind,parent,id);
        if(row==null||(!validUrl(row.entry.url)&&!((configuration(source).source.type==IptvSource.Type.STALKER||configuration(source).source.type==IptvSource.Type.VPORTAL)&&!row.entry.command.isEmpty())))throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        return row;
    }
    public Channel resolve(String source,MediaEntry.Kind kind,String parent,String id)throws SourceException{return resolve(source,kind,parent,id,app.lunatv.player.playback.VodQuality.AUTO);}
    public Channel resolve(String source,MediaEntry.Kind kind,String parent,String id,app.lunatv.player.playback.VodQuality quality)throws SourceException{
        SourceConfiguration config=configuration(source);
        StoredMedia row=playable(source,kind,parent,id);
        String url=row.entry.url;
        if(config.source.type==IptvSource.Type.STALKER)url=sources.portal(config).resolveMedia(config.source,row.entry.command,kind==MediaEntry.Kind.EPISODE?row.entry.episode:0);
        if(config.source.type==IptvSource.Type.VPORTAL)url=new VPortalClient(config).resolve(row.entry.command,quality);
        interrupted();
        StoredMedia latest=playable(source,kind,parent,id);
        if(!SourceService.sameConnection(config,configuration(source))||!row.entry.command.equals(latest.entry.command)||!row.entry.url.equals(latest.entry.url))
            throw new SourceException(SourceException.Kind.CANCELLED);
        ParentalPolicy.Target target=parentalTarget(latest);
        return new Channel(row.entry.name,url,"","",row.entry.poster,"","","","",0,row.entry.headers,Collections.singletonMap("lunatv_vod_age",Integer.toString(target==null?-1:target.minimumAge)));
    }
    public static final class NextEpisodeResult {
        public final StoredMedia next;public final boolean complete;
        NextEpisodeResult(StoredMedia next,boolean complete){this.next=next;this.complete=complete;}
    }
    public final class NextEpisodeLookup {
        private final SourceConfiguration expected;private final StoredMedia current;private final SectionSession session;
        private int offset;private boolean found,complete;private StoredMedia best;
        private NextEpisodeLookup(SourceConfiguration expected,StoredMedia current,SectionSession session){this.expected=expected;this.current=current;this.session=session;}
        public NextEpisodeResult advance()throws SourceException{
            interrupted();
            if(!SourceService.sameConnection(expected,configuration(current.sourceId)))throw new SourceException(SourceException.Kind.CANCELLED);
            StoredMedia latest=playable(current.sourceId,current.entry.kind,current.entry.seriesId,current.entry.id);
            if(!current.entry.command.equals(latest.entry.command))throw new SourceException(SourceException.Kind.CANCELLED);
            if(complete)return new NextEpisodeResult(best,true);
            Slice slice=session.page(offset,500);offset+=slice.rows.size();
            for(StoredMedia row:slice.rows){
                if(row.entry.id.equals(current.entry.id))found=true;
                if(after(row,current)&&(best==null||after(best,row)))best=row;
            }
            // A cached later episode does not establish that the current episode is still in the provider catalogue.
            // Provider pages need not be ordered by season/episode. A later page may contain a closer successor.
            if(!slice.more)complete=true;
            if(complete&&!found)throw new SourceException(SourceException.Kind.INVALID_RESPONSE);
            return new NextEpisodeResult(complete?best:null,complete);
        }
    }
    private static boolean after(StoredMedia a,StoredMedia b){return a.entry.season>b.entry.season||(a.entry.season==b.entry.season&&a.entry.episode>b.entry.episode);}
    public NextEpisodeLookup openNextEpisodeLookup(SourceConfiguration expected,StoredMedia current)throws SourceException{
        if(expected==null||current.entry.kind!=MediaEntry.Kind.EPISODE||!expected.source.id.equals(current.sourceId)||expected.source.type!=IptvSource.Type.VPORTAL)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(!SourceService.sameConnection(expected,configuration(current.sourceId)))throw new SourceException(SourceException.Kind.CANCELLED);
        return new NextEpisodeLookup(expected,current,openEpisodes(current.sourceId,current.entry.seriesId));
    }
    public StoredMedia nextEpisode(StoredMedia current)throws SourceException{
        if(current.entry.kind!=MediaEntry.Kind.EPISODE)return null;
        // Read in bounded pages, using the store's season/episode order across seasons.
        for(int offset=0;offset<MAX_ITEMS;offset+=500){
            List<StoredMedia> rows=episodes(current.sourceId,current.entry.seriesId,null,"",false,false,500,offset);
            for(StoredMedia row:rows)if(row.entry.season>current.entry.season||
                (row.entry.season==current.entry.season&&row.entry.episode>current.entry.episode))return row;
            if(rows.size()<500)break;
        }
        return null;
    }
    public void setFavorite(String source,MediaEntry.Kind kind,String parent,String id,boolean favorite)throws SourceException{
        if(item(source,kind,parent,id)==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        store.setFavorite(source,kind,parent,id,favorite);
    }
    public void saveProgress(String source,MediaEntry.Kind kind,String parent,String id,long position,long duration,boolean completed,long viewedAt)throws SourceException{
        if(item(source,kind,parent,id)==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        store.saveProgress(source,kind,parent,id,position,duration,completed,viewedAt);
    }
}
