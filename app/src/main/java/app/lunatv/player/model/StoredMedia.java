package app.lunatv.player.model;

/** Catalog entry with local viewing state, independent of provider refresh. */
public final class StoredMedia {
    public final String sourceId;
    public final MediaEntry entry;
    public final boolean favorite,completed;
    public final long positionMs,durationMs,lastViewedAt;
    public StoredMedia(String sourceId,MediaEntry entry,boolean favorite,boolean completed,long positionMs,long durationMs,long lastViewedAt){
        this.sourceId=sourceId;this.entry=entry;this.favorite=favorite;this.completed=completed;
        this.positionMs=positionMs;this.durationMs=durationMs;this.lastViewedAt=lastViewedAt;
    }
}
