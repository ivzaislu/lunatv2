package app.lunatv.player.data;
import java.io.StringReader;
import org.junit.Test;
import static org.junit.Assert.*;
public class M3uVodTest {
    @Test public void explicitEpisodesGroupAndKeepHeaders()throws Exception{
        String data="#EXTM3U\n#EXTINF:-1 series-name=\"Show\" season=\"1\" episode=\"2\",Part 2\n#EXTVLCOPT:http-user-agent=EpisodeAgent\nhttps://example.test/two.mp4\n#EXTINF:-1 series-name=\"Show\" season=\"2\" episode=\"1\",Next season\nhttps://example.test/three.mp4\n";
        app.lunatv.player.model.Playlist playlist=M3uParser.parsePlaylist(new StringReader(data),null);
        assertTrue(M3uVod.movies(playlist).isEmpty());assertEquals(1,M3uVod.series(playlist).size());
        String parent=M3uVod.series(playlist).get(0).id;
        java.util.List<app.lunatv.player.model.MediaEntry> episodes=M3uVod.episodes(playlist,parent);
        assertEquals(2,episodes.size());assertEquals(2,episodes.get(0).episode);assertEquals(2,episodes.get(1).season);
        assertEquals("EpisodeAgent",episodes.get(0).headers.get("User-Agent"));
        assertTrue(M3uVod.episodes(playlist,"other").isEmpty());
    }
    @Test public void finiteExtensionsAndExplicitTypeOnly()throws Exception{
        String data="#EXTM3U\n#EXTINF:-1,Movie\nhttps://example.test/film.MKV?token=x\n#EXTINF:-1 type=\"live\",Live\nhttps://example.test/live.mp4\n#EXTINF:-1 group-title=\"Movies\",Ambiguous\nhttps://example.test/live.m3u8\n";
        assertEquals(1,M3uVod.movies(M3uParser.parsePlaylist(new StringReader(data),null)).size());
    }
}
