package app.lunatv.player.playback;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.hls.playlist.*;
import okhttp3.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Worker-only bounded refresh of complete clear MPEG-TS segments, including a pinned master variant. */
@UnstableApi
public final class HlsTimeshiftCapture implements Closeable {
    public static final class RequestFailure extends IOException {
        public final boolean retryable;
        RequestFailure(boolean retryable){super("Time-shift request failed");this.retryable=retryable;}
    }
    private final TimeshiftRing ring;
    private final TimeshiftLimits limits;
    private final long generation;
    private final HttpUrl playlist;
    private HttpUrl mediaUrl;
    private HlsMultivariantPlaylist master=HlsMultivariantPlaylist.EMPTY;
    private final Map<String,String> headers;
    private final OkHttpClient client;
    private final AtomicBoolean busy=new AtomicBoolean();
    private volatile boolean closed;
    private volatile Call active;
    private long nextSequence=-1,endMs;
    private String previousUrl;
    private long previousDurationUs;
    private int discontinuity=-1;
    public HlsTimeshiftCapture(TimeshiftRing ring,TimeshiftLimits limits,String url,Map<String,String> headers){
        this.ring=Objects.requireNonNull(ring);this.limits=Objects.requireNonNull(limits);generation=ring.generation();
        playlist=HttpUrl.parse(url);if(playlist==null||!playlist.username().isEmpty()||!playlist.password().isEmpty())throw new IllegalArgumentException("Invalid HLS URL");
        this.headers=Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        client=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(10,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).callTimeout(20,TimeUnit.SECONDS).build();
    }
    private void check()throws IOException{
        if(closed||Thread.currentThread().isInterrupted()||generation!=ring.generation())throw new InterruptedIOException("Time-shift capture retired");
    }
    private Response get(HttpUrl url)throws IOException{
        check();Request.Builder request=new Request.Builder().url(url).header("User-Agent","LunaTV");
        if(playlist.scheme().equals(url.scheme())&&playlist.host().equals(url.host())&&playlist.port()==url.port()){
            for(Map.Entry<String,String> header:headers.entrySet()){
                String key=header.getKey();if(!key.equalsIgnoreCase("Range")&&!key.equalsIgnoreCase("Host")&&!key.equalsIgnoreCase("Content-Length"))request.header(key,header.getValue());
            }
        }
        request.header("Accept-Encoding","identity");
        Call call=client.newCall(request.build());active=call;
        try{check();Response response=call.execute();if(response.code()!=200||response.body()==null){int code=response.code();response.close();throw new RequestFailure(RetryPolicy.retryHttpStatus(code));}return response;}
        catch(RequestFailure ex){call.cancel();throw ex;}
        catch(IOException ex){call.cancel();check();throw new RequestFailure(true);}
    }
    private HttpUrl safeUrl(HttpUrl base,String value)throws IOException{
        HttpUrl url=base.resolve(value);
        if(url==null||!url.username().isEmpty()||!url.password().isEmpty()||(playlist.isHttps()&&!url.isHttps())||(base.isHttps()&&!url.isHttps()))throw new IOException("Invalid time-shift resource URL");
        return url;
    }
    private HlsPlaylist parse(HttpUrl url,HlsMultivariantPlaylist parent)throws IOException{
        try(Response response=get(url);InputStream input=new NetworkInput(response.body().byteStream());ByteArrayOutputStream data=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];int n;
            while((n=input.read(buffer))!=-1){check();if(data.size()+n>1024*1024)throw new IOException("Time-shift playlist too large");data.write(buffer,0,n);}
            return new HlsPlaylistParser(parent,null).parse(Uri.parse(url.toString()),new ByteArrayInputStream(data.toByteArray()));
        }
    }
    private HlsMediaPlaylist load()throws IOException{
        HttpUrl selected=mediaUrl==null?playlist:mediaUrl;
        HlsPlaylist parsed=parse(selected,master);
        if(parsed instanceof HlsMultivariantPlaylist&&mediaUrl==null){
            master=(HlsMultivariantPlaylist)parsed;
            if(master.variants.isEmpty()||master.variants.size()>64||!master.sessionKeyDrmInitData.isEmpty())throw new IOException("Unsupported time-shift master playlist");
            HlsMultivariantPlaylist.Variant chosen=null;long bandwidth=Long.MAX_VALUE;
            for(HlsMultivariantPlaylist.Variant variant:master.variants){
                // Separate audio/video renditions and iframe-only streams need a different recorder.
                if(variant.audioGroupId!=null||variant.videoGroupId!=null||(variant.format.roleFlags&C.ROLE_FLAG_TRICK_PLAY)!=0)continue;
                long rate=variant.format.peakBitrate>0?variant.format.peakBitrate:Long.MAX_VALUE-1;
                if(chosen==null||rate<bandwidth){chosen=variant;bandwidth=rate;}
            }
            if(chosen==null)throw new IOException("Time-shift requires a muxed HLS variant");
            selected=safeUrl(playlist,chosen.url.toString());
            parsed=parse(selected,master);
        }
        if(!(parsed instanceof HlsMediaPlaylist))throw new IOException("Nested HLS master playlists are unsupported");
        HlsMediaPlaylist media=(HlsMediaPlaylist)parsed;
        if(media.segments.isEmpty()||media.segments.size()>512||!media.trailingParts.isEmpty()||media.mediaSequence<0)throw new IOException("Unsupported time-shift playlist");
        for(HlsMediaPlaylist.Segment segment:media.segments){
            if(segment.initializationSegment!=null||segment.fullSegmentEncryptionKeyUri!=null||segment.drmInitData!=null||segment.byteRangeLength!=C.LENGTH_UNSET||segment.hasGapTag||segment.relativeDiscontinuitySequence!=0||!segment.parts.isEmpty()||segment.durationUs<1000||segment.durationUs/1000>limits.windowMs)
                throw new IOException("Unsupported time-shift segment layout");
        }
        mediaUrl=selected;return media;
    }
    /** Fetches at most eight new segments. First refresh starts with the latest three complete segments. */
    public int refresh()throws IOException{
        if(!busy.compareAndSet(false,true))throw new IOException("Time-shift refresh already active");
        try{
            check();HlsMediaPlaylist media=load();check();
            if(media.mediaSequence>Long.MAX_VALUE-media.segments.size())throw new IOException("Invalid HLS sequence");
            long after=media.mediaSequence+media.segments.size();
            if(nextSequence<0){
                if(!ring.snapshot().isEmpty())throw new IOException("Time-shift capture requires an empty generation");
                nextSequence=Math.max(media.mediaSequence,after-3);discontinuity=media.discontinuitySequence;
            }
            if(discontinuity!=media.discontinuitySequence||nextSequence<media.mediaSequence||nextSequence>after)throw new IOException("HLS window changed; restart time-shift capture");
            if(previousUrl!=null&&nextSequence>media.mediaSequence){
                HlsMediaPlaylist.Segment previous=media.segments.get((int)(nextSequence-1-media.mediaSequence));
                if(!previousUrl.equals(previous.url)||previousDurationUs!=previous.durationUs)throw new IOException("HLS segment identity changed; restart time-shift capture");
            }
            int added=0;
            while(nextSequence<after&&added<8){
                check();HlsMediaPlaylist.Segment segment=media.segments.get((int)(nextSequence-media.mediaSequence));
                HttpUrl url=safeUrl(mediaUrl,segment.url);
                long duration=segment.durationUs/1000;if(endMs>Long.MAX_VALUE-duration)throw new IOException("Time-shift duration overflow");
                try(Response response=get(url)){
                    long size=response.body().contentLength();
                    if(size!=-1&&(size<376||size>limits.segmentBytes||size%188!=0))throw new IOException("Time-shift requires bounded complete MPEG-TS segments");
                    try(InputStream input=new TransportStream(new NetworkInput(response.body().byteStream()))){
                        if(size==-1)ring.appendUnknown(generation,input,limits.segmentBytes,endMs,endMs+duration,()->!closed);
                        else ring.append(generation,input,size,endMs,endMs+duration,()->!closed);
                    }
                }
                endMs+=duration;previousUrl=segment.url;previousDurationUs=segment.durationUs;nextSequence++;added++;
            }
            return added;
        }finally{active=null;busy.set(false);}
    }
    /** Does not own the ring: the screen/service closes the ring after readers detach. */
    @Override public void close(){synchronized(ring){closed=true;}Call call=active;if(call!=null)call.cancel();}
    private final class NetworkInput extends FilterInputStream {
        NetworkInput(InputStream input){super(input);}
        @Override public int read()throws IOException{check();try{return in.read();}catch(IOException ex){check();throw new RequestFailure(true);}}
        @Override public int read(byte[] b,int off,int size)throws IOException{check();try{return in.read(b,off,size);}catch(IOException ex){check();throw new RequestFailure(true);}}
    }
    private static final class TransportStream extends FilterInputStream {
        private long offset;
        TransportStream(InputStream input){super(input);}
        private void validate(int value)throws IOException{if(offset%188==0&&value!=0x47)throw new IOException("Invalid MPEG-TS sync byte");offset++;}
        private void end()throws IOException{if(offset<376||offset%188!=0)throw new IOException("Incomplete MPEG-TS packet");}
        @Override public int read()throws IOException{int value=in.read();if(value>=0)validate(value);else end();return value;}
        @Override public int read(byte[] bytes,int off,int size)throws IOException{int n=in.read(bytes,off,size);for(int i=0;i<n;i++)validate(bytes[off+i]&255);if(n<0)end();return n;}
    }
}
