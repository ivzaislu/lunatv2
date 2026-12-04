package app.lunatv.player.playback;

/** At most one history write per logical tune, not per retry, pause or buffering event. */
public final class HistoryGate {
    private boolean counted;
    public void newTune(){counted=false;}
    public boolean claim(boolean playing,boolean enabled){
        if(!playing||counted)return false;
        counted=true;return enabled;
    }
}
