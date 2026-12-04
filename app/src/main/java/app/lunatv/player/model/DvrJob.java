package app.lunatv.player.model;

/** Durable recording intent. Provider URLs/headers are never part of a job or its log representation. */
public final class DvrJob {
    public enum State { SCHEDULED, RECORDING, COMPLETED, CANCELLED, FAILED, MISSED, INTERRUPTED }
    public enum Reason { NONE, USER, DISABLED, SOURCE_UNAVAILABLE, SOURCE_CHANGED, WINDOW_EXPIRED, TOO_LATE, PROCESS_RESTART, NETWORK, STORAGE, UNSUPPORTED, INCOMPLETE, SYSTEM_RESTRICTED }
    public final String id,sourceId,channelKey,title,channelName;
    public final long startMs,endMs,captureStartMs,captureEndMs,dueMs,createdMs,updatedMs,startedMs,bytesWritten,revision;
    public final State state;
    public final Reason reason;
    public DvrJob(String id,String source,String key,String title,String channelName,long start,long end,long captureStart,long captureEnd,long due,long created,long updated,long started,long bytes,long revision,State state,Reason reason){
        this.id=id;sourceId=source;channelKey=key;this.title=title;this.channelName=channelName;startMs=start;endMs=end;captureStartMs=captureStart;captureEndMs=captureEnd;dueMs=due;createdMs=created;updatedMs=updated;startedMs=started;bytesWritten=bytes;this.revision=revision;this.state=state;this.reason=reason;
    }
    public boolean terminal(){return state!=State.SCHEDULED&&state!=State.RECORDING;}
    @Override public String toString(){return "DvrJob("+state+")";}
}
