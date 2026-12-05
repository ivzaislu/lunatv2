package app.lunatv.player.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Channel {
    public final String name, url, group, tvgId, logo;
    public final String providerId, number, catchup, catchupSource;
    public final int catchupDays;
    public final Map<String,String> headers, attributes;

    public Channel(String name, String url, String group, String tvgId, String logo) {
        this(name,url,group,tvgId,logo,"","","","",0,
            Collections.emptyMap(),Collections.emptyMap());
    }
    public Channel(String name, String url, String group, String tvgId, String logo,
                   String providerId, String number, String catchup, String catchupSource,
                   int catchupDays, Map<String,String> headers, Map<String,String> attributes) {
        this.name=name; this.url=url; this.group=group; this.tvgId=tvgId; this.logo=logo;
        this.providerId=providerId; this.number=number; this.catchup=catchup;
        this.catchupSource=catchupSource; this.catchupDays=Math.max(0,catchupDays);
        this.headers=headers.isEmpty()?Collections.emptyMap():Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        this.attributes=attributes.isEmpty()?Collections.emptyMap():Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }
}
