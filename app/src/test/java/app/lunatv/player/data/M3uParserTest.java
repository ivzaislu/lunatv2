package app.lunatv.player.data;
import org.junit.Test;
import java.io.StringReader;
import app.lunatv.player.model.Channel;
import java.util.List;
import static org.junit.Assert.*;

public class M3uParserTest {
    @Test public void parsesMetadataAndCommaInQuotedGroup() throws Exception {
        String input = "#EXTM3U\n#EXTINF:-1 tvg-id=\"one\" group-title=\"News, World\",Example\nhttps://example.com/live.m3u8\n";
        List<Channel> channels = M3uParser.parse(new StringReader(input));
        assertEquals(1, channels.size());
        assertEquals("News, World", channels.get(0).group);
        assertEquals("Example", channels.get(0).name);
        assertEquals("one", channels.get(0).tvgId);
    }
    @Test public void skipsHlsSegmentsWithoutExtinfMetadata() throws Exception {
        assertTrue(M3uParser.parse(new StringReader("#EXTM3U\n#EXT-X-VERSION:3\nsegment.ts\n")).isEmpty());
    }
}
