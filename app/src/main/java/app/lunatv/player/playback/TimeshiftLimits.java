package app.lunatv.player.playback;
/** Hard budgets for one local buffer, including retired readers and an in-flight write. */
public final class TimeshiftLimits {
    public final long bytes,windowMs,segmentBytes,freeReserveBytes;
    public final int segments;
    public TimeshiftLimits(long bytes,long windowMs,long segmentBytes,long freeReserveBytes,int segments){
        if(bytes<=0||windowMs<=0||segmentBytes<=0||segmentBytes>bytes||freeReserveBytes<0||segments<1||segments>100000)throw new IllegalArgumentException("Invalid time-shift limits");
        this.bytes=bytes;this.windowMs=windowMs;this.segmentBytes=segmentBytes;this.freeReserveBytes=freeReserveBytes;this.segments=segments;
    }
}
