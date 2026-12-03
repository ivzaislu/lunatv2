package app.lunatv.player.model;
import org.junit.Test;
import java.util.Collections;
import java.util.Map;
import static org.junit.Assert.*;
public class StoredChannelTest {
    private StoredChannel row(String source,String name,String url,Map<String,String> headers,Map<String,String> attributes,IptvSource.Type type){
        Channel channel=new Channel(name,url,"Group","epg","","id","","","",0,headers,attributes);
        return new StoredChannel(1,source,"key",channel,ChannelPreferences.DEFAULT,type);
    }
    @Test public void unchangedStreamSurvivesCatalogueMetadataChange(){
        StoredChannel a=row("s","Before","https://example.test/live",Collections.emptyMap(),Collections.emptyMap(),IptvSource.Type.M3U);
        assertTrue(a.samePlayback(row("s","After","https://example.test/live",Collections.emptyMap(),Collections.emptyMap(),IptvSource.Type.M3U)));
        assertFalse(a.samePlayback(row("other","Before","https://example.test/live",Collections.emptyMap(),Collections.emptyMap(),IptvSource.Type.M3U)));
        assertFalse(a.samePlayback(row("s","Before","https://example.test/new",Collections.emptyMap(),Collections.emptyMap(),IptvSource.Type.M3U)));
        assertFalse(a.samePlayback(row("s","Before","https://example.test/live",Collections.singletonMap("User-Agent","new"),Collections.emptyMap(),IptvSource.Type.M3U)));
    }
    @Test public void changedPortalCommandRequiresNewResolution(){
        StoredChannel a=row("s","Before","",Collections.emptyMap(),Collections.singletonMap("stalker_cmd","first"),IptvSource.Type.STALKER);
        assertFalse(a.samePlayback(row("s","Before","",Collections.emptyMap(),Collections.singletonMap("stalker_cmd","second"),IptvSource.Type.STALKER)));
    }
}
