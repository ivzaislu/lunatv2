package app.lunatv.player.data;
import app.lunatv.player.model.Channel;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;
public class ChannelIdentityTest {
    private static Channel c(String name,String url,String epg,String provider){
        return new Channel(name,url,"Group",epg,"",provider,"","","",0,Collections.emptyMap(),Collections.emptyMap());
    }
    @Test public void stableProviderIdSurvivesRenamingAndUrlChange(){
        assertEquals(ChannelIdentity.assign(Arrays.asList(c("A","https://example.test/a","epg","1"))).keySet(),
            ChannelIdentity.assign(Arrays.asList(c("B","https://example.test/b","other","1"))).keySet());
    }
    @Test public void duplicateEpgVariantsAreIndependentOfOrder(){
        Channel a=c("A","https://example.test/a","shared",""),b=c("B","https://example.test/b","shared","");
        assertEquals(2,ChannelIdentity.assign(Arrays.asList(a,b,a)).size());
        assertEquals(ChannelIdentity.assign(Arrays.asList(a,b)).keySet(),ChannelIdentity.assign(Arrays.asList(b,a)).keySet());
    }
    @Test public void urlFallbackAndHashDoesNotExposeCredentials(){
        String key=ChannelIdentity.assign(Arrays.asList(c("A","https://example.test/secret","",""))).keySet().iterator().next();
        assertEquals(64,key.length());assertFalse(key.contains("secret"));
        assertNotEquals(key,ChannelIdentity.assign(Arrays.asList(c("A","https://example.test/new","",""))).keySet().iterator().next());
    }
}
