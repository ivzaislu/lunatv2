package app.lunatv.player.data;

import app.lunatv.player.model.EpgSource;

public final class EpgUpdatePolicy {
    private static final long HOUR=3600000L;
    private EpgUpdatePolicy(){}
    /** Zero disables automatic refresh. Manual refresh is independent. */
    public static boolean due(EpgSource source,long now,int intervalHours){
        return due(source.enabled,source.updatedAt,now,intervalHours);
    }
    public static boolean due(boolean enabled,long updatedAt,long now,int intervalHours){
        if(intervalHours<0||intervalHours>168||now<=0)throw new IllegalArgumentException("Invalid EPG interval");
        return enabled&&intervalHours>0&&(updatedAt<=0||updatedAt>now||
            now-updatedAt>=intervalHours*HOUR);
    }
    public static boolean retryable(SourceException failure){
        return failure.kind==SourceException.Kind.NETWORK||
            failure.kind==SourceException.Kind.HTTP&&(failure.status==408||failure.status==429||failure.status>=500&&failure.status<=599);
    }
    public static long retryDelay(int failedAttempt){return failedAttempt==0?1000:failedAttempt==1?3000:-1;}
}
