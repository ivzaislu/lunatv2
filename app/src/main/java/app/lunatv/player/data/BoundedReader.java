package app.lunatv.player.data;

import java.io.FilterReader;
import java.io.IOException;
import java.io.Reader;

/** Bounds decoded characters, including compressed HTTP responses. */
final class BoundedReader extends FilterReader {
    private long remaining;
    BoundedReader(Reader reader,long limit){super(reader);remaining=limit;}
    @Override public int read(char[] dst,int offset,int length)throws IOException{
        if(length==0)return 0;
        int n=super.read(dst,offset,(int)Math.min(length,remaining+1));
        if(n>remaining)throw new SourceException(SourceException.Kind.TOO_LARGE);
        if(n>0)remaining-=n;
        return n;
    }
    @Override public int read()throws IOException{
        int c=super.read();
        if(c>=0){if(remaining==0)throw new SourceException(SourceException.Kind.TOO_LARGE);remaining--;}
        return c;
    }
    @Override public long skip(long n)throws IOException{
        if(n<0)throw new IllegalArgumentException("Negative skip");
        long count=super.skip(Math.min(n,remaining+1));
        if(count>remaining)throw new SourceException(SourceException.Kind.TOO_LARGE);
        remaining-=count;return count;
    }
    @Override public boolean markSupported(){return false;}
    @Override public void mark(int n)throws IOException{throw new IOException("Mark unsupported");}
    @Override public void reset()throws IOException{throw new IOException("Reset unsupported");}
}
