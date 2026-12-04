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
    /** Fetch first, then insert configuration and catalogue in a single transaction. */
    public void add(SourceConfiguration config)throws SourceException{
        if(config==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(config.source.type==IptvSource.Type.VPORTAL){
            new VPortalClient(config).validateAccess();interrupted();registerLibrary(config);return;
        }
        interrupted();Playlist playlist=client(config).fetch(config.source);interrupted();
        db.install(config,playlist);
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
    public void refresh(String id)throws SourceException{
        interrupted();SourceConfiguration config=db.configuration(id);
        if(config==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(config.source.type==IptvSource.Type.VPORTAL){new VodService(db,this).refreshLibrary(id);return;}
        Playlist playlist=client(config).fetch(config.source);interrupted();
        db.replaceIfCurrent(config,playlist);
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
    public void edit(StoredSource expected,SourceConfiguration old,SourceConfiguration next)throws SourceException{
        if(expected==null||next==null||!expected.id.equals(next.source.id)||expected.type!=next.source.type)
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(next.source.type==IptvSource.Type.VPORTAL){new VPortalClient(next).validateAccess();interrupted();editLibrary(expected,old,next);return;}
        interrupted();Playlist playlist=client(next).fetch(next.source);interrupted();
        db.editVerified(expected,old,next,playlist);
    }
    public void setFavorite(String source,String key,boolean favorite){db.setFavorite(source,key,favorite);}
    public List<StoredChannel> editableChannels(String source){return db.channels(source,true,false);}
    public void renameChannel(String source,String key,String name){db.renameChannel(source,key,name);}
    public void groupChannel(String source,String key,String group){db.groupChannel(source,key,group);}
    public void hideChannel(String source,String key,boolean hidden){db.hideChannel(source,key,hidden);}
    public void moveChannel(String source,String key,int direction){db.moveChannel(source,key,direction);}
    public void resetChannelOrder(String source){db.resetChannelOrder(source);}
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
