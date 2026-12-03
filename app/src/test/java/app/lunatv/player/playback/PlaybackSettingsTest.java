package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class PlaybackSettingsTest {
    @Test public void oldOrInvalidValuesKeepSafeDefaults(){
        assertEquals(BufferProfile.BALANCED,PlaybackSettings.decode(BufferProfile.class,"REMOVED",BufferProfile.BALANCED));
        assertEquals(PictureMode.FIT,PlaybackSettings.decode(PictureMode.class,null,PictureMode.FIT));
        assertEquals(PictureMode.ZOOM,PlaybackSettings.decode(PictureMode.class,"ZOOM",PictureMode.FIT));
        assertEquals(BufferProfile.AUTO,PlaybackSettings.decode(BufferProfile.class,"AUTO",BufferProfile.BALANCED));
    }
}
