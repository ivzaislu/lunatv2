package app.lunatv.player.data;

/** UTC half-open intervals; no wall-clock timezone or DST arithmetic in the scheduler. */
public final class DvrPolicy {
    public static final long MAX_DURATION_MS=24*60*60*1000L,HORIZON_MS=30*24*60*60*1000L,LATE_GRACE_MS=120000;
    private DvrPolicy(){}
    public static final class Window {
        public final long start,end,due;
        private Window(long start,long end,long due){this.start=start;this.end=end;this.due=due;}
    }
    public static Window window(long start,long end,long now,int beforeMinutes,int afterMinutes)throws DvrException{
        if(now<=0||start<0||end<=start||end<=now||end-start>MAX_DURATION_MS||(start>now&&start-now>HORIZON_MS)||beforeMinutes<0||beforeMinutes>30||afterMinutes<0||afterMinutes>30)throw new DvrException(DvrException.Kind.INVALID_SCHEDULE);
        long after=afterMinutes*60000L;
        if(end>Long.MAX_VALUE-after)throw new DvrException(DvrException.Kind.INVALID_SCHEDULE);
        long from=Math.max(now,Math.max(0,start-beforeMinutes*60000L)),until=end+after;
        if(until-from>MAX_DURATION_MS)throw new DvrException(DvrException.Kind.INVALID_SCHEDULE);
        return new Window(from,until,Math.max(from,now));
    }
    public static boolean overlaps(long start,long end,long otherStart,long otherEnd){return start<otherEnd&&otherStart<end;}
    public static boolean tooLate(long due,long now){return now>=due&&now-due>LATE_GRACE_MS;}
}
