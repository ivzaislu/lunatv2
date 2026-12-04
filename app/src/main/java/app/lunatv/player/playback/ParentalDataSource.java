package app.lunatv.player.playback;
import android.net.Uri;
import androidx.media3.datasource.*;
import app.lunatv.player.data.ParentalService;
import java.io.IOException;
import java.util.*;
/** Enforces the same screen grant at open/read, including local recordings and adaptive requests. */
public final class ParentalDataSource implements DataSource {
    private final DataSource source;private final ParentalService parental;private final Object owner;private final app.lunatv.player.data.ParentalPolicy.Target target;
    public ParentalDataSource(DataSource source,ParentalService parental,Object owner){this(source,parental,owner,null);}
    public ParentalDataSource(DataSource source,ParentalService parental,Object owner,app.lunatv.player.data.ParentalPolicy.Target target){this.source=source;this.parental=parental;this.owner=owner;this.target=target;}
    private void check()throws IOException{if(!parental.allowed(owner,target))throw new IOException("Playback locked");}
    public long open(DataSpec spec)throws IOException{check();return source.open(spec);}
    public int read(byte[] buffer,int offset,int length)throws IOException{check();return source.read(buffer,offset,length);}
    public void addTransferListener(TransferListener listener){source.addTransferListener(listener);}
    public Uri getUri(){return source.getUri();}public Map<String,List<String>> getResponseHeaders(){return source.getResponseHeaders();}
    public void close()throws IOException{source.close();}
}
