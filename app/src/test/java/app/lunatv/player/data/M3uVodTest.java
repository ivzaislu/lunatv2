package app.lunatv.player.data;
import java.io.StringReader;
import org.junit.Test;
import static org.junit.Assert.*;
public class M3uVodTest {
    @Test public void finiteExtensionsAndExplicitTypeOnly()throws Exception{
        String data="#EXTM3U\n#EXTINF:-1,Movie\nhttps://example.test/film.MKV?token=x\n#EXTINF:-1 type=\"live\",Live\nhttps://example.test/live.mp4\n#EXTINF:-1 group-title=\"Movies\",Ambiguous\nhttps://example.test/live.m3u8\n";
        assertEquals(1,M3uVod.movies(M3uParser.parsePlaylist(new StringReader(data),null)).size());
    }
}
