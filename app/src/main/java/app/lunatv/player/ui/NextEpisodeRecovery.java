package app.lunatv.player.ui;

/** Only an unfinished explicit successor lookup is saved, never a provider cursor or media result. */
final class NextEpisodeRecovery {
    private boolean running,restored,stopped;
    void restore(boolean pending){restored=pending;}
    void start(){stopped=false;}
    boolean afterMetadata(){boolean pending=restored;restored=false;return pending;}
    void begin(){running=true;restored=false;stopped=false;}
    void complete(){running=false;}
    void stop(){stopped=running||restored;running=false;restored=false;}
    boolean saved(){return running||restored||stopped;}
    void discard(){running=false;restored=false;stopped=false;}
}
