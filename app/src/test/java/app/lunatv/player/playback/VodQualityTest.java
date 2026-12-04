package app.lunatv.player.playback;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;
public class VodQualityTest {
    @Test public void ranksKnownLabelsAndFallsBackDeterministically(){
        assertEquals("SD",VodQuality.LOWEST.choose(Arrays.asList("HD","4K","SD","FHD")));
        assertEquals("4K",VodQuality.HIGHEST.choose(Arrays.asList("1080p","4K","720p")));
        assertEquals("a",VodQuality.HIGHEST.choose(Arrays.asList("z","a")));
        assertNull(VodQuality.AUTO.choose(Collections.emptyList()));
    }
}
