package app.lunatv.player.model;

import java.util.Objects;

/** Independent XMLTV feed. Endpoint can contain credentials and must be protected at rest. */
public final class EpgSource {
    public final String id,name,endpoint,ownerSource;
    public final boolean enabled;
    public final int priority,shiftMinutes;
    public final long updatedAt;
    public EpgSource(String id,String name,String endpoint,boolean enabled,int priority,int shiftMinutes,long updatedAt){this(id,name,endpoint,enabled,priority,shiftMinutes,updatedAt,null);}
    public EpgSource(String id,String name,String endpoint,boolean enabled,int priority,int shiftMinutes,long updatedAt,String ownerSource){
        if(id==null||id.trim().isEmpty()||shiftMinutes < -1440||shiftMinutes > 1440)
            throw new IllegalArgumentException("Invalid EPG source");
        this.id=id;this.name=Objects.requireNonNull(name);this.endpoint=Objects.requireNonNull(endpoint);
        this.enabled=enabled;this.priority=priority;this.shiftMinutes=shiftMinutes;this.updatedAt=updatedAt;this.ownerSource=ownerSource;
    }
    @Override public String toString(){return "EpgSource";}
}
