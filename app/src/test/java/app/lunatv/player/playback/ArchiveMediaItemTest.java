package app.lunatv.player.playback;
import androidx.media3.common.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class ArchiveMediaItemTest {
    @Test public void archiveIsClippedButNextLiveItemHasNoArchiveBoundary(){
        MediaItem archive=PlaybackController.mediaItem("archive","https://example.test/stream",3600000);
        assertEquals(0,archive.clippingConfiguration.startPositionMs);assertEquals(3600000,archive.clippingConfiguration.endPositionMs);
        MediaItem live=PlaybackController.mediaItem("live","https://example.test/stream",0);
        assertEquals(C.TIME_END_OF_SOURCE,live.clippingConfiguration.endPositionMs);assertEquals("live",live.mediaId);
    }
}
