package app.lunatv.player.ui;
import app.lunatv.player.data.AppLanguage;
import java.util.Arrays;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;
public class VisibleArtworkTest {
    @Test public void visibleUrlsDeduplicateAndExcludeInvalidValues(){
        List<String> urls=Arrays.asList("https://example.test/a","https://example.test/b","https://example.test/b","file:///test","https://example.test/c");
        assertEquals(Collections.singleton("https://example.test/b"),VisibleArtwork.wanted(urls,1,3));
        assertTrue(VisibleArtwork.wanted(urls,5,1).isEmpty());
    }
    @Test public void visibleRequestsAreBounded(){
        List<String> urls=new ArrayList<>();
        for(int i=0;i<100;i++)urls.add("https://example.test/"+i);
        assertEquals(24,VisibleArtwork.wanted(urls,0,100).size());
        assertEquals(1,VisibleArtwork.wanted(urls,99,Integer.MAX_VALUE).size());
    }
    @Test public void supportedLanguagesDecodeSafely(){
        assertSame(AppLanguage.SYSTEM,AppLanguage.decode("unknown"));
        assertNull(AppLanguage.SYSTEM.locale());
        assertEquals("ru",AppLanguage.RUSSIAN.locale().getLanguage());
        assertEquals("de",AppLanguage.GERMAN.locale().getLanguage());
        assertEquals("en",AppLanguage.ENGLISH.locale().getLanguage());
    }
}
