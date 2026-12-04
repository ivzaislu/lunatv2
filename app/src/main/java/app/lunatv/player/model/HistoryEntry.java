package app.lunatv.player.model;

/** Local viewing metadata, no stream URL or provider credentials. */
public final class HistoryEntry {
    public final String sourceId,channelKey;
    public final long viewedAt;
    public HistoryEntry(String sourceId,String channelKey,long viewedAt){
        this.sourceId=sourceId;this.channelKey=channelKey;this.viewedAt=viewedAt;
    }
}
