package app.lunatv.player.model;
public final class ProgrammeReminder {
    public enum State { PENDING, POSTING, SENT, CANCELLED, MISSED }
    public enum Reason { NONE, USER, DISABLED, SOURCE_UNAVAILABLE, SOURCE_CHANGED, TOO_LATE, SYSTEM_RESTRICTED, PROCESS_RESTART, CLOCK_CHANGED, DELIVERY_UNCONFIRMED }
    public final String id,source,key,title,channel;public final long start,end,due,revision;public final State state;public final Reason reason;
    public ProgrammeReminder(String id,String source,String key,String title,String channel,long start,long end,long due,long revision,State state,Reason reason){this.id=id;this.source=source;this.key=key;this.title=title;this.channel=channel;this.start=start;this.end=end;this.due=due;this.revision=revision;this.state=state;this.reason=reason;}
    public boolean pending(){return state==State.PENDING||state==State.POSTING;}
}
