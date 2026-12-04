package app.lunatv.player.data;
import app.lunatv.player.model.*;
import java.util.Objects;
/** Blocking facade. Does not fall back to live, and rechecks source/channel identity before returning a URL. */
public final class CatchupService {
    private final ChannelDb db;
    private final CatchupSettings settings;
    private final SourceService sources;
    public CatchupService(ChannelDb db){this(db,null);}
    public CatchupService(ChannelDb db,CatchupSettings settings){this(db,settings,new SourceService(db));}
    public CatchupService(ChannelDb db,CatchupSettings settings,SourceService sources){this.db=db;this.settings=settings;this.sources=sources;}
    public static CatchupPolicy.Availability availability(StoredChannel row,long start,long end,long now){
        if(row==null)return CatchupPolicy.Availability.NO_ARCHIVE;
        if(row.sourceType==IptvSource.Type.M3U)return CatchupPolicy.build(row.channel,start,end,now).availability;
        if((row.sourceType==IptvSource.Type.XTREAM&&"xtream".equals(row.channel.catchup))||(row.sourceType==IptvSource.Type.STALKER&&"stalker".equals(row.channel.catchup)))return CatchupPolicy.window(row.channel,start,end,now);
        return CatchupPolicy.Availability.UNSUPPORTED_MODE;
    }
    private SourceConfiguration configuration(String source)throws SourceException{
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
        try{SourceConfiguration result=db.configuration(source);if(result==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);return result;}
        catch(IllegalArgumentException ex){throw new SourceException(SourceException.Kind.CANCELLED);}
    }
    public CatchupPolicy.Result prepare(SourceConfiguration expected,String key,long start,long end,long now)throws SourceException{
        if(expected==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(settings!=null&&!settings.enabled())throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        if(!SourceService.sameConnection(expected,configuration(expected.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
        StoredChannel row=db.enabledChannel(expected.source.id,key);CatchupPolicy.Availability state=availability(row,start,end,now);
        if(!SourceService.sameConnection(expected,configuration(expected.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
        Channel placeholder=row==null?null:new Channel(row.displayChannel().name,"",row.channel.group,row.channel.tvgId,row.channel.logo);
        return new CatchupPolicy.Result(state,state==CatchupPolicy.Availability.AVAILABLE?placeholder:null,state==CatchupPolicy.Availability.AVAILABLE?end-start:0);
    }
    public CatchupPolicy.Result resolve(SourceConfiguration expected,String key,long start,long end,long now)throws SourceException{
        if(expected==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(!SourceService.sameConnection(expected,configuration(expected.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
        CatchupPolicy.Result result=resolve(expected.source.id,key,start,end,now);
        if(!SourceService.sameConnection(expected,configuration(expected.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
        return result;
    }
    public long position(String source,String key,long start,long end){if(settings!=null&&!settings.resume())return 0;return ArchiveProgress.position(db.getReadableDatabase(),source,key,start,end);}
    public void saveProgress(SourceConfiguration expected,String key,long start,long end,long position,long now)throws SourceException{
        if(expected==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        android.database.sqlite.SQLiteDatabase database=db.getWritableDatabase();database.beginTransaction();
        try{
            if(settings!=null&&!settings.enabled())throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
            if(!SourceService.sameConnection(expected,configuration(expected.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
            StoredChannel current=db.enabledChannel(expected.source.id,key);
            if(availability(current,start,end,now)!=CatchupPolicy.Availability.AVAILABLE)throw new SourceException(SourceException.Kind.CANCELLED);
            ArchiveProgress.save(database,expected.source.id,key,start,end,position,now);database.setTransactionSuccessful();
        }finally{database.endTransaction();}
    }
    public CatchupPolicy.Result resolve(String source,String channelKey,long start,long end,long now)throws SourceException{
        if(settings!=null&&!settings.enabled())throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
        StoredChannel row=db.enabledChannel(source,channelKey);
        if(row==null)throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        SourceConfiguration config=configuration(source);
        if(config==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        CatchupPolicy.Availability available=availability(row,start,end,now);
        if(available!=CatchupPolicy.Availability.AVAILABLE)return new CatchupPolicy.Result(available,null,0);
        CatchupPolicy.Result result;
        if(row.sourceType==IptvSource.Type.M3U)result=CatchupPolicy.build(row.displayChannel(),start,end,now);
        else {
            String link;
            if(row.sourceType==IptvSource.Type.XTREAM){
                try{link=new XtreamClient(config.username,config.password,XtreamClient.Format.valueOf(config.outputFormat)).archive(config.source,row.channel,start,end);}
                catch(IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
            }else link=sources.portal(config).resolveArchive(config.source,row.channel,start,end);
            Channel display=row.displayChannel();Channel stream=new Channel(display.name,link,display.group,display.tvgId,display.logo);
            result=new CatchupPolicy.Result(CatchupPolicy.Availability.AVAILABLE,stream,end-start);
        }
        if(settings!=null&&!settings.enabled())throw new SourceException(SourceException.Kind.CANCELLED);
        StoredChannel latest=db.enabledChannel(source,channelKey);
        if(Thread.currentThread().isInterrupted()||latest==null||!SourceService.sameConnection(config,configuration(source))||!row.samePlayback(latest)||
            row.channel.catchupDays!=latest.channel.catchupDays||!Objects.equals(row.channel.catchup,latest.channel.catchup)||!Objects.equals(row.channel.catchupSource,latest.channel.catchupSource)||!row.channel.attributes.equals(latest.channel.attributes))
            throw new SourceException(SourceException.Kind.CANCELLED);
        return result;
    }
}
