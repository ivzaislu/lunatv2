package app.lunatv.player.data;
import org.junit.Test;
import okhttp3.HttpUrl;
import static org.junit.Assert.*;
public class XtreamArchiveTest {
    private static long instant(String iso){return java.time.Instant.parse(iso).toEpochMilli();}
    @Test public void formatsProviderTimezoneAndEscapesCredentials()throws Exception{
        long start=instant("2024-06-01T10:00:00Z"),end=start+3600001;
        HttpUrl url=HttpUrl.parse(XtreamClient.archiveUrl(HttpUrl.parse("https://example.test/api"),"demo/user","secret?key","7",start,end,"Europe/Berlin"));
        assertEquals("api",url.pathSegments().get(0));assertEquals("timeshift",url.pathSegments().get(1));assertEquals("demo/user",url.pathSegments().get(2));assertEquals("secret?key",url.pathSegments().get(3));assertEquals("61",url.pathSegments().get(4));assertEquals("2024-06-01:12-00",url.pathSegments().get(5));assertEquals("7.ts",url.pathSegments().get(6));
    }
    @Test public void rejectsUnknownZoneSubminuteStartAndAmbiguousDst(){
        HttpUrl base=HttpUrl.parse("https://example.test/");long start=instant("2024-06-01T10:00:00Z");
        assertThrows(SourceException.class,()->XtreamClient.archiveUrl(base,"u","p","7",start,start+3600000,"Wrong/Zone"));
        assertThrows(SourceException.class,()->XtreamClient.archiveUrl(base,"u","p","7",start+1000,start+3600000,"UTC"));
        long fold=instant("2024-10-27T00:30:00Z");assertThrows(SourceException.class,()->XtreamClient.archiveUrl(base,"u","p","7",fold,fold+3600000,"Europe/Berlin"));
    }
}
