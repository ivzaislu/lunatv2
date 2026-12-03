package app.lunatv.player.playback;

/** Starting values, to be tuned on real Android TV hardware. */
public enum BufferProfile {
    FAST(4000,15000,600,1500),
    BALANCED(12000,35000,1200,3000),
    STABLE(25000,60000,2500,6000),
    AUTO(12000,35000,1200,3000); // Logical mode; controller selects a concrete profile.
    public final int minMs,maxMs,startMs,rebufferMs;
    BufferProfile(int min,int max,int start,int rebuffer) {
        minMs=min;maxMs=max;startMs=start;rebufferMs=rebuffer;
    }
}
