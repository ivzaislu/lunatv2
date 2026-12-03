package app.lunatv.player.data;
import org.junit.Test;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.ProviderCategory;
import java.util.List;
import org.json.JSONException;
import static org.junit.Assert.*;

public class StalkerParserTest {
    @Test public void handshakeAndPaginatedChannels() throws Exception {
        assertEquals("test-token",StalkerParser.token("{\"js\":{\"token\":\"test-token\"}}"));
        List<ProviderCategory> cats=StalkerParser.categories("{\"js\":[{\"id\":\"2\",\"title\":\"News\"}]}");
        StalkerParser.Page<Channel> page=StalkerParser.channels("{\"js\":{\"total_items\":75,\"max_page_items\":\"14\",\"data\":[{\"id\":1,\"name\":\"One\",\"tv_genre_id\":\"2\",\"cmd\":\"ffmpeg http://localhost/ch/1\",\"tv_archive_duration\":3}]}}",cats);
        assertEquals(75,page.totalItems);assertEquals(14,page.pageSize);
        Channel c=page.items.get(0);assertEquals("News",c.group);assertEquals("",c.url);
        assertEquals("ffmpeg http://localhost/ch/1",c.attributes.get("stalker_cmd"));
        assertEquals(3,c.catchupDays);
    }
    @Test public void resolvedLinkOnlyAllowsHttp() throws Exception {
        assertEquals("https://example.com/stream.ts",StalkerParser.resolvedLink("{\"js\":{\"cmd\":\"ffmpeg https://example.com/stream.ts\"}}"));
        assertThrows(JSONException.class,()->StalkerParser.resolvedLink("{\"js\":{\"cmd\":\"ffmpeg file:///etc/passwd\"}}"));
        assertThrows(JSONException.class,()->StalkerParser.token("{\"js\":{}}"));
    }
}
