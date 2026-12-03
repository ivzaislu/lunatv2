package app.lunatv.player.model;

/** Registry metadata only. Connection configurations are intentionally not stored here yet. */
public final class StoredSource {
    public final String id,name;
    public final IptvSource.Type type;
    public final boolean enabled;
    public final long updatedAt;
    public StoredSource(String id,IptvSource.Type type,String name,boolean enabled,long updatedAt){
        this.id=id;this.type=type;this.name=name;this.enabled=enabled;this.updatedAt=updatedAt;
    }
}
