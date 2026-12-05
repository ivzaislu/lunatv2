package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import app.lunatv.player.model.SourceConfiguration;
import app.lunatv.player.model.StoredChannel;
import app.lunatv.player.model.StoredSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Shared blocking provider service. UI calls catalogue methods on its IO worker. */
public final class SourceService {
    private final ChannelDb db;
    private final PlaylistClient m3u=new PlaylistClient();
    private final Map<String,Session> sessions=new LinkedHashMap<>(16,0.75f,true);
    private static final class Session {
        final SourceConfiguration config;final StalkerClient client;
        Session(SourceConfiguration config,StalkerClient client){this.config=config;this.client=client;}
    }
    public SourceService(ChannelDb db){this.db=Objects.requireNonNull(db);}
    static boolean sameConnection(SourceConfiguration a,SourceConfiguration b){
        return a!=null&&b!=null&&a.source.id.equals(b.source.id)&&a.source.type==b.source.type&&
            a.source.endpoint.equals(b.source.endpoint)&&a.source.requestHeaders.equals(b.source.requestHeaders)&&
            a.username.equals(b.username)&&a.password.equals(b.password)&&a.registeredMac.equals(b.registeredMac)&&
            a.outputFormat.equals(b.outputFormat)&&a.catalogueMode.equals(b.catalogueMode);
    }
    synchronized StalkerClient portal(SourceConfiguration config)throws SourceException{
        Session existing=sessions.get(config.source.id);
        if(existing!=null&&sameConnection(existing.config,config))return existing.client;
        try{
            StalkerClient client=new StalkerClient(config.source,config.registeredMac,StalkerClient.CatalogueMode.valueOf(config.catalogueMode));
            sessions.put(config.source.id,new Session(config,client));
            if(sessions.size()>8)sessions.remove(sessions.keySet().iterator().next());
            return client;
        }catch(IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
    }
    private SourceClient client(SourceConfiguration config)throws SourceException{
        try{
            switch(config.source.type){
                case M3U:return m3u;
                case XTREAM:return new XtreamClient(config.username,config.password,XtreamClient.Format.valueOf(config.outputFormat));
                case STALKER:return portal(config);
                default:throw new SourceException(SourceException.Kind.INVALID_SOURCE);
            }
        }catch(IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
    }
    private static void interrupted()throws SourceException{
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
    }
    static boolean mayKeepVerified(SourceException failure){
        switch(failure.kind){
            case INVALID_RESPONSE:case INCOMPLETE_CATALOGUE:case EMPTY_PLAYLIST:case UNSUPPORTED_FORMAT:case HTTP:case NETWORK:case TOO_LARGE:return true;
            default:return false;
        }
    }
    /** Fetch first, then insert configuration and catalogue in a single transaction. */
    /** Returns true if at least one Stalker catalogue failed but another was saved. */
    public boolean add(SourceConfiguration config)throws SourceException{
        if(config==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(config.source.type==IptvSource.Type.VPORTAL){
            new VPortalClient(config).validateAccess();interrupted();registerLibrary(config);return false;
        }
        interrupted();Playlist playlist;boolean incomplete=false;
        Map<String,Channel> verified=config.source.type==IptvSource.Type.STALKER?new LinkedHashMap<>():null;
        try{playlist=fetchLive(config,verified);}
        catch(SourceException failure){
            if(verified==null||!portal(config).authenticated()||!mayKeepVerified(failure))throw failure;
            if(verified.isEmpty())return installStalkerMediaOnly(config,failure);
            playlist=verifiedPlaylist(verified);incomplete=true;
        }
        interrupted();if(verified!=null)CatalogueProgress.publish(CatalogueProgress.Stage.SAVING,playlist.channels.size(),-1);db.install(config,playlist);
        if(config.source.type==IptvSource.Type.STALKER){
            StalkerClient.diagnostic(incomplete,"source="+Integer.toHexString(config.source.id.hashCode())+" kind=LIVE saved="+playlist.channels.size()+" complete="+!incomplete);
            boolean mediaFailed=refreshStalkerMedia(config);return incomplete||mediaFailed;
        }
        return false;
    }
    private static Playlist verifiedPlaylist(Map<String,Channel> verified){return new Playlist(new java.util.ArrayList<>(verified.values()),java.util.Collections.emptyList(),java.util.Collections.emptyMap());}
    /** An authenticated portal may expose media but no compatible Live catalogue. Fetch first;
     * publish the source and all successfully validated media together, never an empty registry entry. */
    private boolean installStalkerMediaOnly(SourceConfiguration config,SourceException liveFailure)throws SourceException{
        VodService vod=new VodService(db,this);java.util.List<VodService.StalkerMedia> ready=new java.util.ArrayList<>();
        String tag=Integer.toHexString(config.source.id.hashCode());
        for(app.lunatv.player.model.MediaEntry.Kind kind:new app.lunatv.player.model.MediaEntry.Kind[]{app.lunatv.player.model.MediaEntry.Kind.MOVIE,app.lunatv.player.model.MediaEntry.Kind.SERIES}){
            interrupted();StalkerClient.diagnostic(false,"source="+tag+" kind="+kind+" stage=initial fetch after Live failure");
            try{ready.add(vod.fetchStalker(config,kind,java.util.Collections.emptyList()));}
            catch(SourceException failure){if(failure.kind==SourceException.Kind.CANCELLED)throw failure;StalkerClient.diagnostic(true,"source="+tag+" kind="+kind+" result="+failure.kind+" http="+failure.status);}
        }
        interrupted();if(ready.isEmpty())throw liveFailure;
        android.database.sqlite.SQLiteDatabase database=db.getWritableDatabase();database.beginTransaction();
        try{db.register(config);for(VodService.StalkerMedia media:ready){vod.saveStalker(config,media);interrupted();}database.setTransactionSuccessful();}
        finally{database.endTransaction();}
        for(VodService.StalkerMedia media:ready)StalkerClient.diagnostic(false,"source="+tag+" kind="+media.kind+" saved="+media.entries.size()+" complete="+(media.failure==null)+" (Live unavailable)");
        return true;
    }
    /** Offline VOD-only registration. Does not claim network/catalogue validation. */
    public void registerLibrary(SourceConfiguration config)throws SourceException{
        interrupted();VPortalLink.validate(config);db.register(config);
    }
    public void editLibrary(StoredSource expected,SourceConfiguration old,SourceConfiguration next)throws SourceException{
        interrupted();VPortalLink.validate(next);
        db.editVerified(expected,old,next,new Playlist(java.util.Collections.emptyList(),java.util.Collections.emptyList(),java.util.Collections.emptyMap()));
    }
    public void importM3u(String url)throws SourceException{
        interrupted();Playlist p=m3u.fetch(IptvSource.m3u(url));interrupted();db.replace(url,p);
    }
    public boolean refresh(String id)throws SourceException{
        interrupted();SourceConfiguration config=db.configuration(id);
        if(config==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(config.source.type==IptvSource.Type.VPORTAL){new VodService(db,this).refreshLibrary(id);return false;}
        boolean liveFailed=false;
        Map<String,Channel> verified=config.source.type==IptvSource.Type.STALKER?new LinkedHashMap<>():null;
        try{
            Playlist playlist=fetchLive(config,verified);interrupted();
            if(verified!=null)CatalogueProgress.publish(CatalogueProgress.Stage.SAVING,playlist.channels.size(),-1);
            db.replaceIfCurrent(config,playlist);
            if(config.source.type==IptvSource.Type.STALKER)StalkerClient.diagnostic(false,"source="+Integer.toHexString(id.hashCode())+" kind=LIVE saved");
        }catch(SourceException failure){
            if(config.source.type!=IptvSource.Type.STALKER||Thread.currentThread().isInterrupted())throw failure;
            liveFailed=true;StalkerClient.diagnostic(true,"source="+Integer.toHexString(id.hashCode())+" kind=LIVE result="+failure.kind+" http="+failure.status);
            if(verified!=null&&!verified.isEmpty()&&mayKeepVerified(failure)&&portal(config).authenticated()){
                CatalogueProgress.publish(CatalogueProgress.Stage.SAVING,verified.size(),-1);
                db.mergeIfCurrent(config,verifiedPlaylist(verified));
                StalkerClient.diagnostic(true,"source="+Integer.toHexString(id.hashCode())+" kind=LIVE merged="+verified.size()+" complete=false");
            }
        }catch(RuntimeException failure){
            if(config.source.type!=IptvSource.Type.STALKER)throw failure;
            liveFailed=true;StalkerClient.diagnostic(true,"source="+Integer.toHexString(id.hashCode())+" kind=LIVE result=LOCAL_STORAGE");
        }
        if(config.source.type==IptvSource.Type.STALKER){
            boolean mediaFailed=refreshStalkerMedia(config);
            return liveFailed||mediaFailed;
        }
        return false;
    }
    private Playlist fetchLive(SourceConfiguration config)throws SourceException{return fetchLive(config,null);}
    private Playlist fetchLive(SourceConfiguration config,Map<String,Channel> verified)throws SourceException{
        if(config.source.type!=IptvSource.Type.STALKER)return client(config).fetch(config.source);
        String tag=Integer.toHexString(config.source.id.hashCode());long start=System.nanoTime();
        CatalogueProgress.publish(CatalogueProgress.Stage.LIVE,0,-1);
        StalkerClient.diagnostic(false,"source="+tag+" kind=LIVE stage=fetch start");
        try{
            Playlist playlist=portal(config).fetch(config.source,verified);
            StalkerClient.diagnostic(false,"source="+tag+" kind=LIVE stage=fetched rows="+playlist.channels.size()+" ms="+((System.nanoTime()-start)/1000000));
            return playlist;
        }catch(SourceException failure){
            StalkerClient.diagnostic(true,"source="+tag+" kind=LIVE result="+failure.kind+" http="+failure.status+" ms="+((System.nanoTime()-start)/1000000));
            throw failure;
        }
    }
    private boolean refreshStalkerMedia(SourceConfiguration config){
        VodService vod=new VodService(db,this);boolean failed=false;
        for(app.lunatv.player.model.MediaEntry.Kind kind:new app.lunatv.player.model.MediaEntry.Kind[]{app.lunatv.player.model.MediaEntry.Kind.MOVIE,app.lunatv.player.model.MediaEntry.Kind.SERIES}){
            if(Thread.currentThread().isInterrupted())return true;
            try{vod.refreshStalker(config,kind);}
            catch(SourceException|RuntimeException failure){failed=true;}
        }
        StalkerClient.diagnostic(failed,"source="+Integer.toHexString(config.source.id.hashCode())+" mediaPass="+(failed?"partial":"ok"));
        return failed;
    }
    public StoredSource source(String id){
        for(StoredSource source:db.sources())if(source.id.equals(id))return source;
        throw new IllegalArgumentException("Unknown source");
    }
    public SourceConfiguration configuration(String id){return db.configuration(id);}
    public void rename(String id,String name){
        if(name==null||name.trim().isEmpty())throw new IllegalArgumentException("Missing source name");
        source(id);db.renameSource(id,name.trim());
    }
    public void setEnabled(String id,boolean enabled){source(id);db.setSourceEnabled(id,enabled);}
    public void delete(String id){
        source(id);db.deleteSource(id);
        synchronized(this){sessions.remove(id);}
    }
    public boolean edit(StoredSource expected,SourceConfiguration old,SourceConfiguration next)throws SourceException{
        if(expected==null||next==null||!expected.id.equals(next.source.id)||expected.type!=next.source.type)
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(next.source.type==IptvSource.Type.VPORTAL){new VPortalClient(next).validateAccess();interrupted();editLibrary(expected,old,next);return false;}
        interrupted();Playlist playlist=fetchLive(next);interrupted();
        db.editVerified(expected,old,next,playlist);
        return expected.enabled&&next.source.type==IptvSource.Type.STALKER&&refreshStalkerMedia(next);
    }
    public void setFavorite(String source,String key,boolean favorite){db.setFavorite(source,key,favorite);}
    public List<StoredChannel> editableChannels(String source){return db.channels(source,true,false);}
    public void renameChannel(String source,String key,String name){db.renameChannel(source,key,name);}
    public void groupChannel(String source,String key,String group){db.groupChannel(source,key,group);}
    public void hideChannel(String source,String key,boolean hidden){db.hideChannel(source,key,hidden);}
    public void moveChannel(String source,String key,int direction){db.moveChannel(source,key,direction);}
    public void resetChannelOrder(String source){db.resetChannelOrder(source);}
    public List<StoredChannel> navigationChannels(){long start=android.os.SystemClock.elapsedRealtime();List<StoredChannel> rows=db.navigationChannels();android.util.Log.i("LunaCatalogue","navigation-metadata-v1 rows="+rows.size()+" readMs="+(android.os.SystemClock.elapsedRealtime()-start));return rows;}
    public StoredChannel enabledChannel(String source,String key){return db.enabledChannel(source,key);}
    public String channelLogo(String value){
        ChannelLogoRef ref=ChannelLogoRef.parse(value);if(ref==null)return null;
        StoredChannel row=db.enabledChannel(ref.source,ref.key);
        return row!=null&&ref.revision.equals(row.protectedRevision)?row.channel.logo:null;
    }
    public static final class PlaybackBinding {
        public final StoredChannel row;public final Channel stream;
        PlaybackBinding(StoredChannel row,Channel stream){this.row=row;this.stream=stream;}
    }
    public PlaybackBinding resolvePlayback(String source,String key)throws SourceException{
        interrupted();StoredChannel row=db.enabledChannel(source,key);SourceConfiguration config=db.configuration(source);
        if(row==null||config==null)throw new SourceException(SourceException.Kind.CANCELLED);
        Channel stream=row.sourceType==IptvSource.Type.STALKER?resolve(source,key):row.displayChannel();interrupted();
        StoredChannel latest=db.enabledChannel(source,key);
        if(latest==null||!row.samePlayback(latest)||!sameConnection(config,db.configuration(source)))throw new SourceException(SourceException.Kind.CANCELLED);
        return new PlaybackBinding(latest,stream);
    }
    public List<StoredChannel> channels(){return db.channels(null,false,false);}
    public List<StoredSource> sources(){return db.sources();}
    /** Called for every portal playback attempt, including reconnection. */
    public Channel resolve(String sourceId,String channelKey)throws SourceException{
        interrupted();
        StoredChannel row=db.enabledChannel(sourceId,channelKey);
        if(row==null||row.sourceType!=IptvSource.Type.STALKER)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        SourceConfiguration config=db.configuration(sourceId);
        if(config==null||config.source.type!=IptvSource.Type.STALKER)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        String url=portal(config).resolve(config.source,row.channel);interrupted();
        // Reject responses belonging to a deleted/disabled source or changed portal configuration.
        StoredChannel latest=db.enabledChannel(sourceId,channelKey);
        if(latest==null||!sameConnection(config,db.configuration(sourceId))||
            !Objects.equals(row.channel.attributes.get("stalker_cmd"),latest.channel.attributes.get("stalker_cmd")))
            throw new SourceException(SourceException.Kind.CANCELLED);
        Channel c=latest.displayChannel();
        return new Channel(c.name,url,c.group,c.tvgId,c.logo,c.providerId,c.number,c.catchup,c.catchupSource,
            c.catchupDays,c.headers,c.attributes);
    }
}
