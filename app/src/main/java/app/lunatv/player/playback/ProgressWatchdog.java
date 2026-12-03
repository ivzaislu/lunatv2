package app.lunatv.player.playback;

/** Monotonic, testable live playback recovery policy. All timestamps are elapsed realtime. */
public final class ProgressWatchdog {
    public enum Mode { INACTIVE, WAITING, PLAYING }
    public enum Decision { NONE, RECOVER, STABLE }
    static final long WAIT_TIMEOUT_MS=25000, STALL_TIMEOUT_MS=12000, STABLE_MS=30000;
    private Mode mode=Mode.INACTIVE;
    private long since, lastProgress, stableSince, lastPosition;
    private boolean reportedStable;
    public void reset(){mode=Mode.INACTIVE;reportedStable=false;}
    public Decision sample(long now,Mode next,long position){
        if(next==Mode.INACTIVE){reset();return Decision.NONE;}
        if(next!=mode){
            mode=next;since=now;lastProgress=now;stableSince=now;lastPosition=position;reportedStable=false;
            return Decision.NONE;
        }
        if(next==Mode.WAITING)return now-since>=WAIT_TIMEOUT_MS?Decision.RECOVER:Decision.NONE;
        if(position!=lastPosition){
            // A long gap without progress interrupts the continuous-stability interval.
            if(now-lastProgress>3000){stableSince=now;reportedStable=false;}
            lastPosition=position;lastProgress=now;
        }else{
            if(now-lastProgress>=STALL_TIMEOUT_MS)return Decision.RECOVER;
            if(now-lastProgress>3000){stableSince=now;reportedStable=false;}
        }
        if(!reportedStable&&now-stableSince>=STABLE_MS&&now-lastProgress<=3000){
            reportedStable=true;return Decision.STABLE;
        }
        return Decision.NONE;
    }
}
