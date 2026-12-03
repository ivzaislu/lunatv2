package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class AudioSettingsTest {
    @Test public void stableLanguageTags(){
        assertArrayEquals(new String[]{"ru"},TrackLanguage.RUSSIAN.tags());
        assertArrayEquals(new String[]{"de"},TrackLanguage.GERMAN.tags());
        assertArrayEquals(new String[]{"en"},TrackLanguage.ENGLISH.tags());
        assertEquals(0,TrackLanguage.AUTO.tags().length);
        assertEquals(0,TrackLanguage.OFF.tags().length);
    }
    @Test public void oldSettingsHaveSafeDefaults(){
        assertEquals(AudioOutputMode.AUTO,PlaybackSettings.decode(AudioOutputMode.class,null,AudioOutputMode.AUTO));
        assertEquals(AudioOutputMode.PCM,PlaybackSettings.decode(AudioOutputMode.class,"PCM",AudioOutputMode.AUTO));
        assertEquals(TrackLanguage.AUTO,PlaybackSettings.decode(TrackLanguage.class,"INVALID",TrackLanguage.AUTO));
    }
}
