package app.lunatv.player.data;
import org.junit.Test;
import java.io.StringReader;
import java.io.IOException;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.Playlist;
import java.util.List;
import static org.junit.Assert.*;

public class M3uParserTest {
    @Test public void metadataAndRelativeUrls() throws Exception {
        String input = "\uFEFF#EXTM3U x-tvg-url=\"guide.xml,https://example.net/other.xml\" catchup-days=3\r\n"
            +"#EXTINF:-1 tvg-id=\"one\" group-title=\"News, World\" tvg-chno=7 catchup='append',Example\r\n"
            +"#EXTVLCOPT:http-user-agent=TestTV\r\n#EXTVLCOPT:http-referrer=https://example.com/\r\nlive.m3u8\r\n";
        Playlist playlist=M3uParser.parsePlaylist(new StringReader(input),"https://example.com/list.m3u");
        assertEquals(1,playlist.channels.size());
        Channel c=playlist.channels.get(0);
        assertEquals("News, World",c.group);
        assertEquals("Example",c.name);
        assertEquals("one",c.tvgId);
        assertEquals("7",c.number);
        assertEquals(3,c.catchupDays);
        assertEquals("append",c.catchup);
        assertEquals("TestTV",c.headers.get("User-Agent"));
        assertEquals("https://example.com/",c.headers.get("Referer"));
        assertEquals("https://example.com/live.m3u8",c.url);
        assertEquals("https://example.com/guide.xml",playlist.epgUrls.get(0));
        assertEquals(2,playlist.epgUrls.size());
    }
    @Test public void rejectsHlsManifestInsteadOfImportingSegments() {
        assertThrows(IOException.class,()->M3uParser.parsePlaylist(new StringReader(
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:4,\nsegment.ts\n"),"https://example.com/live.m3u8"));
    }
    @Test public void groupOverrideAndInvalidScheme() throws Exception {
        List<Channel> c=M3uParser.parse(new StringReader("#EXTM3U\n#EXTINF:-1,One\n#EXTGRP:Kids\nhttps://example.com/1\n"
            +"#EXTINF:-1,Two\nfile:///etc/passwd\n"));
        assertEquals(1,c.size());assertEquals("Kids",c.get(0).group);
    }
}
