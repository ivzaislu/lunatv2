package app.lunatv.player.recording;
import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.*;
import java.io.*;
/** Bound local source. Each open reader keeps its own deletion lease after the screen closes. */
@UnstableApi
public final class DvrPlayback implements Closeable {
    private final DvrFiles.ReadLease lease;private final Uri uri;private boolean closed;
    public DvrPlayback(String id,DvrFiles.ReadLease lease){this.lease=lease;uri=Uri.parse("dvr://"+id+"/recording.ts");}
    public Uri uri(){return uri;}
    public DataSource.Factory factory(){return Local::new;}
    @Override public synchronized void close(){closed=true;lease.close();}
    private synchronized DvrFiles.ReadLease retain(Uri requested)throws IOException{if(closed||!uri.equals(requested))throw new IOException("Recording resource unavailable");return lease.retain();}
    private final class Local extends BaseDataSource {
        private DvrFiles.ReadLease held;private FileInputStream input;private long left;private boolean started;
        Local(){super(false);}
        public long open(DataSpec spec)throws IOException{
            if(input!=null||spec.httpMethod!=DataSpec.HTTP_METHOD_GET)throw new IOException("Invalid local recording request");transferInitializing(spec);
            DvrFiles.ReadLease next=retain(spec.uri);FileInputStream opened=null;
            try{
                if(spec.position<0||spec.position>next.bytes)throw new EOFException("Recording range unavailable");
                opened=new FileInputStream(next.file);opened.getChannel().position(spec.position);left=next.bytes-spec.position;if(spec.length!=C.LENGTH_UNSET)left=Math.min(left,spec.length);
                held=next;input=opened;started=true;transferStarted(spec);return left;
            }catch(IOException|RuntimeException ex){if(opened!=null)opened.close();next.close();throw ex;}
        }
        public int read(byte[] b,int off,int count)throws IOException{
            if(input==null)throw new IOException("Recording reader closed");if(count==0)return 0;if(left==0)return C.RESULT_END_OF_INPUT;
            int n=input.read(b,off,(int)Math.min(left,count));if(n<0)throw new EOFException("Recording file truncated");left-=n;if(n>0)bytesTransferred(n);return n;
        }
        public Uri getUri(){return input==null?null:uri;}
        public void close()throws IOException{try{if(input!=null)input.close();}finally{input=null;if(held!=null)held.close();held=null;left=0;if(started){started=false;transferEnded();}}}
    }
}
