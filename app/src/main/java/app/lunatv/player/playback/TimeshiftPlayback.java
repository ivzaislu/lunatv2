package app.lunatv.player.playback;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Local, finite HLS view. The owner closes this after detaching it from the player. */
@UnstableApi
public final class TimeshiftPlayback implements Closeable {
    private final TimeshiftRing ring;
    private final TimeshiftRing.Snapshot snapshot;
    private final List<TimeshiftRing.Segment> segments;
    private final String base="timeshift://"+UUID.randomUUID()+"/";
    private final byte[] manifest;
    private boolean closed;
    public final long startMs,durationMs;
    public TimeshiftPlayback(TimeshiftRing ring,long generation)throws IOException{
        this(ring,generation,0);
    }
    public TimeshiftPlayback(TimeshiftRing ring,long generation,long fromMs)throws IOException{
        this.ring=ring;snapshot=ring.retain(generation,fromMs);segments=snapshot.segments();
        startMs=segments.get(0).startMs;long end=startMs,target=1;
        StringBuilder rows=new StringBuilder();
        try{
            for(int i=0;i<segments.size();i++){
                TimeshiftRing.Segment segment=segments.get(i);
                if(segment.startMs!=end)throw new IOException("Non-contiguous time-shift snapshot");
                long length=segment.endMs-segment.startMs;end=segment.endMs;
                target=Math.max(target,(length+999)/1000);
                rows.append("#EXTINF:").append(String.format(Locale.ROOT,"%.3f",length/1000d)).append(",\n")
                    .append(base).append(i).append(".ts\n");
            }
            durationMs=end-startMs;
            manifest=("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:"+target+
                "\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n"+rows+"#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8);
        }catch(IOException|RuntimeException ex){snapshot.close();throw ex;}
    }
    boolean owns(TimeshiftRing candidate){return ring==candidate;}
    public Uri uri(){return Uri.parse(base+"index.m3u8");}
    public DataSource.Factory factory(){return LocalSource::new;}
    @Override public synchronized void close()throws IOException{closed=true;snapshot.close();}
    private synchronized InputStream input(Uri uri)throws IOException{
        if(closed)throw new IOException("Time-shift playback closed");
        String value=uri.toString();
        if(value.equals(base+"index.m3u8"))return new ByteArrayInputStream(manifest);
        if(!value.startsWith(base))throw new IOException("Unknown time-shift resource");
        String name=value.substring(base.length());
        for(int i=0;i<segments.size();i++)if(name.equals(i+".ts"))return snapshot.open(i);
        throw new IOException("Unknown time-shift segment");
    }
    private final class LocalSource extends BaseDataSource {
        private InputStream input;
        private Uri uri;
        private long remaining;
        private boolean started;
        LocalSource(){super(false);}
        @Override public long open(DataSpec spec)throws IOException{
            if(input!=null)throw new IOException("Time-shift source already open");
            transferInitializing(spec);
            if(spec.httpMethod!=DataSpec.HTTP_METHOD_GET)throw new IOException("Unsupported local method");
            InputStream opened=TimeshiftPlayback.this.input(spec.uri);
            try{
                long size=opened instanceof TimeshiftRing.Reader?((TimeshiftRing.Reader)opened).segment().bytes:manifest.length;
                if(spec.position<0||spec.position>size)throw new EOFException("Time-shift range outside resource");
                long skip=spec.position;
                while(skip>0){long n=opened.skip(skip);if(n>0)skip-=n;else{if(opened.read()<0)throw new EOFException("Short local segment");skip--;}}
                remaining=size-spec.position;if(spec.length!=C.LENGTH_UNSET)remaining=Math.min(remaining,spec.length);
                input=opened;uri=spec.uri;started=true;transferStarted(spec);return remaining;
            }catch(IOException|RuntimeException ex){opened.close();throw ex;}
        }
        @Override public int read(byte[] buffer,int offset,int length)throws IOException{
            if(input==null)throw new IOException("Time-shift source not open");
            if(length==0)return 0;if(remaining==0)return C.RESULT_END_OF_INPUT;
            int n=input.read(buffer,offset,(int)Math.min(remaining,length));
            if(n<0)throw new EOFException("Truncated local time-shift segment");
            remaining-=n;if(n>0)bytesTransferred(n);return n;
        }
        @Override public Uri getUri(){return uri;}
        @Override public void close()throws IOException{
            try{if(input!=null)input.close();}finally{input=null;uri=null;remaining=0;if(started){started=false;transferEnded();}}
        }
    }
}
