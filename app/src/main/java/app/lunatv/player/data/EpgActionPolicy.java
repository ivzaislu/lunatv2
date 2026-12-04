package app.lunatv.player.data;

/** Shared, network-free timing checks for programme actions. Services still authorize and validate on execution. */
public final class EpgActionPolicy {
    public static final long REMINDER_HORIZON_MS=30*24*60*60*1000L;
    private EpgActionPolicy() {}

    public static boolean validRange(long start,long end,long now){
        return now>0&&start>=0&&end>start;
    }
    public static boolean canRemind(long start,long end,long now){
        return validRange(start,end,now)&&start>now&&start-now<=REMINDER_HORIZON_MS;
    }
    public static boolean canRecord(long start,long end,long now,int beforeMinutes,int afterMinutes){
        try{DvrPolicy.window(start,end,now,beforeMinutes,afterMinutes);return true;}
        catch(DvrException invalid){return false;}
    }
}
