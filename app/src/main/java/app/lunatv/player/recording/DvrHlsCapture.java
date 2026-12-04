package app.lunatv.player.recording;
import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.hls.playlist.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import okhttp3.*;
/** Bounded clear/muxed TS HLS. Only complete validated segments reach the DVR writer. */
@UnstableApi
public final class DvrHlsCapture {
    public static final int PLAYLIST_BYTES=1024*1024,SEGMENT_BYTES=8*1024*1024;
    public static final class Incomplete extends IOException {public Incomplete(){super("Recording HLS sequence interrupted");}}
    public interface Sink {Response get(HttpUrl url)throws IOException;void check()throws IOException;void segmentStarted();void append(byte[] bytes)throws IOException;}
    private final HttpUrl origin;private final Sink sink;
    private HttpUrl mediaUrl;private HlsMultivariantPlaylist master=HlsMultivariantPlaylist.EMPTY;
    private long next=-1,target=-1,previousDuration;private int discontinuity;private String previousUrl;
    public DvrHlsCapture(HttpUrl origin,Sink sink){this.origin=origin;this.sink=sink;}
    public static final class Result {public final int added;public final boolean ended;public final long reloadMs;Result(int added,boolean ended,long reload){this.added=added;this.ended=ended;reloadMs=reload;}}
    private HttpUrl safe(HttpUrl base,String value)throws IOException{
        HttpUrl url=base.resolve(value);if(url==null||!url.username().isEmpty()||!url.password().isEmpty()||(origin.isHttps()&&!url.isHttps())||(base.isHttps()&&!url.isHttps()))throw new TransportPackets.Unsupported();return url;
    }
    private byte[] bounded(InputStream input,int limit)throws IOException{
        ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int count;
        while(true){sink.check();count=input.read(buffer);if(count<0)break;if(data.size()>limit-count)throw new TransportPackets.Unsupported();data.write(buffer,0,count);}sink.check();return data.toByteArray();
    }
    private HlsPlaylist parse(HttpUrl url,InputStream input)throws IOException{
        byte[] bytes=bounded(input,PLAYLIST_BYTES);
        String text=new String(bytes,StandardCharsets.UTF_8);
        for(String tag:new String[]{"#EXT-X-SESSION-KEY:","#EXT-X-PART", "#EXT-X-SKIP:","#EXT-X-PRELOAD-HINT:","#EXT-X-I-FRAMES-ONLY","#EXT-X-DEFINE:"})if(text.contains(tag))throw new TransportPackets.Unsupported();
        try{return new HlsPlaylistParser(master,null).parse(Uri.parse(url.toString()),new ByteArrayInputStream(bytes));}catch(IOException|RuntimeException invalid){throw new TransportPackets.Unsupported();}
    }
    private HlsPlaylist load(HttpUrl url)throws IOException{try(Response response=sink.get(url)){return parse(url,response.body().byteStream());}}
    public Result begin(InputStream input)throws IOException{
        HlsPlaylist parsed=parse(origin,input);mediaUrl=origin;
        if(parsed instanceof HlsMultivariantPlaylist){
            master=(HlsMultivariantPlaylist)parsed;
            if(master.variants.isEmpty()||master.variants.size()>64||!master.sessionKeyDrmInitData.isEmpty())throw new TransportPackets.Unsupported();
            HlsMultivariantPlaylist.Variant chosen=null;long bandwidth=Long.MAX_VALUE;
            for(HlsMultivariantPlaylist.Variant variant:master.variants){
                if(variant.audioGroupId!=null||variant.videoGroupId!=null||(variant.format.roleFlags&C.ROLE_FLAG_TRICK_PLAY)!=0)continue;
                long rate=variant.format.peakBitrate>0?variant.format.peakBitrate:Long.MAX_VALUE-1;
                if(chosen==null||rate<bandwidth){chosen=variant;bandwidth=rate;}
            }
            if(chosen==null)throw new TransportPackets.Unsupported();mediaUrl=safe(origin,chosen.url.toString());parsed=load(mediaUrl);
        }
        return consume(parsed);
    }
    public Result refresh()throws IOException{return consume(load(mediaUrl));}
    private Result consume(HlsPlaylist parsed)throws IOException{
        if(!(parsed instanceof HlsMediaPlaylist))throw new TransportPackets.Unsupported();HlsMediaPlaylist media=(HlsMediaPlaylist)parsed;
        if(media.segments.isEmpty()||media.segments.size()>512||!media.trailingParts.isEmpty()||media.mediaSequence<0||media.mediaSequence>Long.MAX_VALUE-media.segments.size()||media.targetDurationUs<100000||media.targetDurationUs>30000000)throw new TransportPackets.Unsupported();
        for(HlsMediaPlaylist.Segment segment:media.segments)if(segment.initializationSegment!=null||segment.fullSegmentEncryptionKeyUri!=null||segment.drmInitData!=null||segment.byteRangeLength!=C.LENGTH_UNSET||segment.hasGapTag||segment.relativeDiscontinuitySequence!=0||!segment.parts.isEmpty()||segment.durationUs<1000||segment.durationUs>media.targetDurationUs+500000)throw new TransportPackets.Unsupported();
        long after=media.mediaSequence+media.segments.size();
        if(next<0){next=after-1;target=media.targetDurationUs;discontinuity=media.discontinuitySequence;}
        if(target!=media.targetDurationUs||discontinuity!=media.discontinuitySequence||next<media.mediaSequence||next>after)throw new Incomplete();
        if(previousUrl!=null&&next>media.mediaSequence){HlsMediaPlaylist.Segment previous=media.segments.get((int)(next-1-media.mediaSequence));if(!previousUrl.equals(previous.url)||previousDuration!=previous.durationUs)throw new Incomplete();}
        int added=0;
        while(next<after&&added<8){
            sink.check();HlsMediaPlaylist.Segment segment=media.segments.get((int)(next-media.mediaSequence));
            sink.segmentStarted();
            try(Response response=sink.get(safe(mediaUrl,segment.url))){
                long length=response.body().contentLength();if(length!=-1&&(length<376||length>SEGMENT_BYTES||length%188!=0))throw new TransportPackets.Unsupported();
                byte[] bytes=bounded(response.body().byteStream(),SEGMENT_BYTES);if(bytes.length<376||(length!=-1&&bytes.length!=length))throw new Incomplete();TransportPackets.validate(bytes,0,bytes.length);sink.check();sink.append(bytes);
            }
            previousUrl=segment.url;previousDuration=segment.durationUs;next++;added++;
        }
        // A backlog is consumed before reloading; ordinary polling respects target/half-target spacing.
        if(next<after)throw new Incomplete();
        return new Result(added,media.hasEndTag,Math.max(100,media.targetDurationUs/(added>0?1000:2000)));
    }
}
