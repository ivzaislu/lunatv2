package app.lunatv.player.data;
import app.lunatv.player.model.*;
import java.util.Objects;
/** Blocking facade. Does not fall back to live, and rechecks source/channel identity before returning a URL. */
public final class CatchupService {
    private final ChannelDb db;
    private final CatchupSettings settings;
    public CatchupService(ChannelDb db){this(db,null);}
    public CatchupService(ChannelDb db,CatchupSettings settings){this.db=db;this.settings=settings;}
    public CatchupPolicy.Result resolve(SourceConfiguration expected,String key,long start,long end,long now)throws SourceException{
        if(!SourceService.sameConnection(expected,db.configuration(expected.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
        CatchupPolicy.Result result=resolve(expected.source.id,key,start,end,now);
        if(!SourceService.sameConnection(expected,db.configuration(expected.source.id)))throw new SourceException(SourceException.Kind.CANCELLED);
        return result;
    }
    public long position(String source,String key,long start,long end){return ArchiveProgress.position(db.getReadableDatabase(),source,key,start,end);}
    public void saveProgress(SourceConfiguration expected,String key,long start,long end,long position,long now)throws SourceException{
        android.database.sqlite.SQLiteDatabase database=db.getWritableDatabase();database.beginTransaction();
        try{
            CatchupPolicy.Result result=resolve(expected,key,start,end,now);
            if(result.availability!=CatchupPolicy.Availability.AVAILABLE)throw new SourceException(SourceException.Kind.CANCELLED);
            ArchiveProgress.save(database,expected.source.id,key,start,end,position,now);database.setTransactionSuccessful();
        }finally{database.endTransaction();}
    }
    public CatchupPolicy.Result resolve(String source,String channelKey,long start,long end,long now)throws SourceException{
        if(settings!=null&&!settings.enabled())throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
        StoredChannel row=db.enabledChannel(source,channelKey);
        if(row==null||row.sourceType!=IptvSource.Type.M3U)throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        SourceConfiguration config=db.configuration(source);
        if(config==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        CatchupPolicy.Result result=CatchupPolicy.build(row.displayChannel(),start,end,now);
        StoredChannel latest=db.enabledChannel(source,channelKey);
        if(Thread.currentThread().isInterrupted()||latest==null||!SourceService.sameConnection(config,db.configuration(source))||!row.samePlayback(latest)||
            row.channel.catchupDays!=latest.channel.catchupDays||!Objects.equals(row.channel.catchup,latest.channel.catchup)||!Objects.equals(row.channel.catchupSource,latest.channel.catchupSource)||!row.channel.attributes.equals(latest.channel.attributes))
            throw new SourceException(SourceException.Kind.CANCELLED);
        return result;
    }
}
