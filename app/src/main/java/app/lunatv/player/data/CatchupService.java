package app.lunatv.player.data;
import app.lunatv.player.model.*;
import java.util.Objects;
/** Blocking facade. Does not fall back to live, and rechecks source/channel identity before returning a URL. */
public final class CatchupService {
    private final ChannelDb db;
    public CatchupService(ChannelDb db){this.db=db;}
    public CatchupPolicy.Result resolve(String source,String channelKey,long start,long end,long now)throws SourceException{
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
