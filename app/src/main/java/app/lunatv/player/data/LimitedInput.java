package app.lunatv.player.data;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Counts bytes even after decompression, and cooperatively checks thread interruption. */
final class LimitedInput extends FilterInputStream {
    private long remaining;
    LimitedInput(InputStream input,long limit){super(input);if(limit<1)throw new IllegalArgumentException("Invalid limit");remaining=limit;}
    private void check()throws IOException{
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
    }
    private int count(int n)throws IOException{
        if(n>remaining)throw new SourceException(SourceException.Kind.TOO_LARGE);
        if(n>0)remaining-=n;return n;
    }
    @Override public int read()throws IOException{check();int b=in.read();if(b>=0)count(1);return b;}
    @Override public int read(byte[] b,int off,int len)throws IOException{
        check();if(len==0)return 0;return count(in.read(b,off,(int)Math.min(len,remaining+1)));
    }
    @Override public long skip(long n)throws IOException{
        if(n<=0)return 0;
        byte[] buffer=new byte[(int)Math.min(n,8192)];long total=0;
        while(total<n){int read=read(buffer,0,(int)Math.min(buffer.length,n-total));if(read<0)break;total+=read;}
        return total;
    }
    @Override public boolean markSupported(){return false;}
    @Override public synchronized void mark(int n){}
    @Override public synchronized void reset()throws IOException{throw new IOException("Mark unsupported");}
}
