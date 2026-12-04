package app.lunatv.player.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Stable identity is independent of the endpoint and of provider credentials. */
public final class IptvSource {
    public enum Type { M3U, XTREAM, STALKER, VPORTAL }
    public final String id, name, endpoint;
    public final Type type;
    public final Map<String,String> requestHeaders;
    public IptvSource(String id, Type type, String name, String endpoint, Map<String,String> headers) {
        if(id==null||id.trim().isEmpty())throw new IllegalArgumentException("Missing source identity");
        this.id=id;this.type=Objects.requireNonNull(type);this.name=Objects.requireNonNull(name);
        this.endpoint=Objects.requireNonNull(endpoint);
        this.requestHeaders=Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(headers)));
    }
    public static IptvSource m3u(String endpoint){
        return new IptvSource(UUID.randomUUID().toString(),Type.M3U,"",endpoint,Collections.emptyMap());
    }
    // Never include endpoints or request headers in diagnostics.
    @Override public String toString(){return "IptvSource("+type+")";}
}
