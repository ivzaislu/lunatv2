package app.lunatv.player.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Playlist {
    public final List<Channel> channels;
    public final List<String> epgUrls;
    public final Map<String,String> attributes;
    public Playlist(List<Channel> channels,List<String> epgUrls,Map<String,String> attributes) {
        this.channels=Collections.unmodifiableList(new ArrayList<>(channels));
        this.epgUrls=Collections.unmodifiableList(new ArrayList<>(epgUrls));
        this.attributes=Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }
}
