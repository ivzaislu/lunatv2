package app.lunatv.player.data;
import app.lunatv.player.model.*;
import app.lunatv.player.playback.MultiviewSession.Ref;
import java.util.List;
/** Shared catalogue and fresh resolution for every pane/retry. Blocking worker API. */
public final class MultiviewService {
    private final ChannelDb db;private final SourceService sources;private final MultiviewSettings settings;
    public MultiviewService(ChannelDb db,SourceService sources,MultiviewSettings settings){this.db=db;this.sources=sources;this.settings=settings;}
    public List<StoredChannel> page(int offset){return db.channelPage(100,offset);}
    public Channel resolve(Ref ref)throws SourceException{
        if(!settings.enabled()||Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
        StoredChannel row=db.enabledChannel(ref.source,ref.key);if(row==null)throw new SourceException(SourceException.Kind.CANCELLED);
        SourceConfiguration before=db.configuration(ref.source);if(before==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        Channel stream=row.sourceType==IptvSource.Type.STALKER?sources.resolve(ref.source,ref.key):row.displayChannel();
        StoredChannel latest=db.enabledChannel(ref.source,ref.key);
        if(!settings.enabled()||Thread.currentThread().isInterrupted()||latest==null||!row.samePlayback(latest)||!SourceService.sameConnection(before,db.configuration(ref.source)))throw new SourceException(SourceException.Kind.CANCELLED);
        return stream;
    }
}
