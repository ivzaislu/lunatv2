package app.lunatv.player.data;
import app.lunatv.player.model.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class VPortalLinkTest {
    @Test public void separatesCredentialAndNormalizesBase()throws Exception{
        VPortalLink link=VPortalLink.parse("portal::[key:synthetic-secret]https://example.test/api/v1");
        SourceConfiguration config=link.configuration("library","Library");
        assertEquals(IptvSource.Type.VPORTAL,config.source.type);
        assertEquals("https://example.test/api/v1/",config.source.endpoint);
        assertEquals("synthetic-secret",config.password);
        assertFalse(link.toString().contains("synthetic"));assertFalse(config.toString().contains("example.test"));
        VPortalLink.validate(config);
    }
    @Test public void acceptsCabinetEscapedScheme()throws Exception{
        SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic]http\\://example.test/api/v1/").configuration("v","Library");
        assertEquals("http://example.test/api/v1/",config.source.endpoint);
    }
    @Test public void rejectsMalformedLinksWithoutIncludingSecrets(){
        String[] invalid={"portal::[key:]https://example.test/","portal::[key:secret]file:///tmp/x",
            "portal::[key:secret]https://user:pass@example.test/","portal::[key:secret]https://example.test/?key=x",
            "portal::[key:secret]https://example.test/#x","portal::[key:sec ret]https://example.test/",
            "portal::[key:secret]https://example.test/\npath","https://example.test/"};
        for(String link:invalid){SourceException ex=assertThrows(SourceException.class,()->VPortalLink.parse(link));assertFalse(ex.toString().contains("secret"));}
    }
}
