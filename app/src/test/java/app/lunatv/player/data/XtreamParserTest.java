package app.lunatv.player.data;
import org.junit.Test;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.MediaEntry;
import app.lunatv.player.model.ProviderCategory;
import java.util.List;
import static org.junit.Assert.*;

public class XtreamParserTest {
    @Test public void accountAcceptsStringOrNumberFields() throws Exception {
        XtreamParser.Account a=XtreamParser.account("{\"user_info\":{\"auth\":1,\"status\":\"Active\",\"max_connections\":\"2\",\"active_cons\":1,\"allowed_output_formats\":[\"ts\",\"m3u8\"]},\"server_info\":{\"timezone\":\"Europe/Berlin\"}}");
        assertTrue(a.authenticated);assertEquals(2,a.maxConnections);assertEquals(1,a.activeConnections);
        assertEquals("Europe/Berlin",a.serverTimezone);assertEquals(2,a.outputFormats.size());
    }
    @Test public void mapsCategoriesAndEscapesCredentials() throws Exception {
        List<ProviderCategory> cats=XtreamParser.categories("[{\"category_id\":\"8\",\"category_name\":\"News\"}]");
        Channel c=XtreamParser.live("[{\"stream_id\":123,\"name\":\"Example\",\"category_id\":8,\"tv_archive\":\"1\",\"tv_archive_duration\":\"7\",\"epg_channel_id\":\"id\"}]",
            "https://example.com","u/name","p?word","m3u8",cats).get(0);
        assertEquals("News",c.group);assertEquals(7,c.catchupDays);assertEquals("id",c.tvgId);
        assertEquals("https://example.com/live/u%2Fname/p%3Fword/123.m3u8",c.url);
    }
    @Test public void parsesMoviesAndEpisodes() throws Exception {
        MediaEntry movie=XtreamParser.movies("[{\"stream_id\":4,\"name\":\"Film\",\"container_extension\":\"mkv\"}]","https://example.com/base/","u","p").get(0);
        assertEquals("https://example.com/base/movie/u/p/4.mkv",movie.url);
        List<MediaEntry> episodes=XtreamParser.episodes("{\"episodes\":{\"2\":[{\"id\":\"20\",\"episode_num\":2,\"title\":\"Second\"}],\"1\":[{\"id\":\"10\",\"episode_num\":\"1\",\"title\":\"First\"}]}}","9","https://example.com","u","p");
        assertEquals("10",episodes.get(0).id);assertEquals(2,episodes.get(1).season);assertEquals("9",episodes.get(0).seriesId);
    }
}
