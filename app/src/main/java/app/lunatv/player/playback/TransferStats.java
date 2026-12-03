package app.lunatv.player.playback;

/** Thread-safe per-attempt HTTP payload meter; five one-second buckets, not encoded media bitrate. */
public final class TransferStats {
    private static final int WINDOW=5;
    private final long started;
    private final long[] seconds=new long[WINDOW], counts=new long[WINDOW];
    private long total;
    public TransferStats(long started){
        this.started=started;java.util.Arrays.fill(seconds,Long.MIN_VALUE);
    }
    public synchronized void add(long now,int bytes){
        if(now<started||bytes<=0)return;
        long second=now/1000;int slot=(int)(second%WINDOW);
        if(seconds[slot]!=second){seconds[slot]=second;counts[slot]=0;}
        counts[slot]+=bytes;total+=bytes;
    }
    public static final class Reading {
        public final long bitsPerSecond,totalBytes;
        Reading(long bitsPerSecond,long totalBytes){this.bitsPerSecond=bitsPerSecond;this.totalBytes=totalBytes;}
    }
    public synchronized Reading read(long now){
        long elapsed=now-started;
        if(elapsed<1000)return new Reading(-1,total);
        long current=now/1000,sum=0;
        for(int i=0;i<WINDOW;i++)if(seconds[i]>=current-WINDOW+1&&seconds[i]<=current)sum+=counts[i];
        // Quantized rolling interval: current partial second plus four full seconds.
        long from=Math.max(started,(current-WINDOW+1)*1000);
        long duration=Math.max(1000,now-from);
        return new Reading(Math.round(sum*8000.0/duration),total);
    }
}
