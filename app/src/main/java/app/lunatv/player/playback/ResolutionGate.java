package app.lunatv.player.playback;

/** Main-thread ticket gate: late provider responses cannot activate a superseded tune. */
final class ResolutionGate {
    private long sequence;
    long next(){return ++sequence;}
    void invalidate(){sequence++;}
    boolean current(long ticket){return ticket==sequence;}
}
