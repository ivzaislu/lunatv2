package app.lunatv.player.model;

/** Non-secret metadata for guide management screens. */
public final class EpgFeedInfo {
    public final String id,name,ownerSource,ownerName;
    public final boolean enabled,ownerEnabled;
    public final int priority,shiftMinutes;
    public final long updatedAt;
    public EpgFeedInfo(String id,String name,boolean enabled,int priority,int shiftMinutes,long updatedAt,String ownerSource,String ownerName,boolean ownerEnabled){
        this.id=id;this.name=name;this.enabled=enabled;this.priority=priority;this.shiftMinutes=shiftMinutes;this.updatedAt=updatedAt;
        this.ownerSource=ownerSource;this.ownerName=ownerName;this.ownerEnabled=ownerEnabled;
    }
    public boolean active(){return enabled&&(ownerSource==null||ownerEnabled);}
}
