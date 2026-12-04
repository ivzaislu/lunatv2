package app.lunatv.player.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class AppearancePolicyTest {
    @Test public void invalidDensityUsesNormalAndSizesAreOrdered(){
        assertSame(GuideDensity.NORMAL,GuideDensity.decode(null));
        assertSame(GuideDensity.NORMAL,GuideDensity.decode("invalid"));
        assertSame(GuideDensity.COMPACT,GuideDensity.decode("COMPACT"));
        assertTrue(GuideDensity.COMPACT.rowDp<GuideDensity.NORMAL.rowDp);
        assertTrue(GuideDensity.LARGE.rowDp>GuideDensity.NORMAL.rowDp);
        assertTrue(GuideDensity.LARGE.scaled(16)>16);
    }
    @Test public void artworkRejectsNonHttpAndUserInfo(){
        assertNull(ArtworkPolicy.url("file:///data/local/test.png"));
        assertNull(ArtworkPolicy.url("https://user:pass@example.test/p.png"));
        assertNull(ArtworkPolicy.url("data:image/png;base64,abc"));
        assertEquals("https://example.test/p.png",ArtworkPolicy.url("https://example.test/p.png#test").toString());
    }
    @Test public void artworkSamplingRejectsOversizedDimensionsAndBoundsDecode(){
        assertEquals(0,ArtworkPolicy.sample(0,200));
        assertEquals(0,ArtworkPolicy.sample(20000,100));
        assertEquals(0,ArtworkPolicy.sample(10000,10000));
        assertEquals(1,ArtworkPolicy.sample(640,480));
        assertEquals(4,ArtworkPolicy.sample(4000,3000));
        assertEquals(2,ArtworkPolicy.sample(1025,600));
    }
    @Test public void logosUseSmallIndependentDecodeLimit(){
        assertEquals(1,ArtworkPolicy.sample(128,96,ArtworkPolicy.LOGO_EDGE));
        assertEquals(8,ArtworkPolicy.sample(1024,768,ArtworkPolicy.LOGO_EDGE));
        assertEquals(32,ArtworkPolicy.sample(4000,3000,ArtworkPolicy.LOGO_EDGE));
        assertThrows(IllegalArgumentException.class,()->ArtworkPolicy.sample(640,480,0));
    }

}
