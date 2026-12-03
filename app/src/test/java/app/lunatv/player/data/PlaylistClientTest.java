package app.lunatv.player.data;

import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import static org.junit.Assert.*;

public class PlaylistClientTest {
    private static final String M3U="#EXTM3U x-tvg-url=\"guide.xml\"\n#EXTINF:-1 tvg-id=\"one\",One\nstream.ts\n";
    private static MockResponse reply(String text){return new MockResponse().setBody(text);}
    private static IptvSource source(String url,Map<String,String> headers){
        return new IptvSource("test-id",IptvSource.Type.M3U,"Test",url,headers);
    }
    private static SourceException failure(PlaylistClient c,IptvSource s)throws Exception{
        try{c.fetch(s);fail("Expected import failure");return null;}
        catch(SourceException e){return e;}
    }
    @Test public void fetchPreservesMetadataAndFinalRelativeBase()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location","/dir/list.m3u"));
            server.enqueue(reply(M3U));server.start();
            Playlist p=new PlaylistClient().fetch(source(server.url("/old").toString(),Collections.singletonMap("User-Agent","TestTV")));
            assertEquals(server.url("/dir/stream.ts").toString(),p.channels.get(0).url);
            assertEquals(server.url("/dir/guide.xml").toString(),p.epgUrls.get(0));
            assertEquals("TestTV",server.takeRequest().getHeader("User-Agent"));
            assertEquals("TestTV",server.takeRequest().getHeader("User-Agent"));
        }
    }
    @Test public void crossOriginRedirectDropsCustomHeaders()throws Exception{
        try(MockWebServer a=new MockWebServer();MockWebServer b=new MockWebServer()){
            a.start();b.start();a.enqueue(new MockResponse().setResponseCode(302).addHeader("Location",b.url("/list").toString()));
            b.enqueue(reply(M3U));Map<String,String> headers=new LinkedHashMap<>();
            headers.put("Authorization","Bearer synthetic");headers.put("Cookie","test=synthetic");headers.put("Referer","https://example.test/private");
            new PlaylistClient().fetch(source(a.url("/list").toString(),headers));
            assertEquals("Bearer synthetic",a.takeRequest().getHeader("Authorization"));
            RecordedRequest redirected=b.takeRequest();
            assertNull(redirected.getHeader("Authorization"));assertNull(redirected.getHeader("Cookie"));
            assertNull(redirected.getHeader("Referer"));assertEquals("LunaTV",redirected.getHeader("User-Agent"));
        }
    }
    @Test public void errorsDoNotExposeEndpointOrResponse()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setResponseCode(401).setBody("synthetic-secret"));server.start();
            SourceException e=failure(new PlaylistClient(),source(server.url("/secret-password").toString(),Collections.emptyMap()));
            assertEquals(SourceException.Kind.HTTP,e.kind);assertEquals(401,e.status);
            assertFalse(e.toString().contains("secret"));assertNull(e.getCause());
        }
    }
    @Test public void rejectsEmptyAndHlsAndOversizedResponses()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("#EXTM3U\n"));
            server.enqueue(reply("#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\nsegment.ts\n"));
            server.enqueue(reply(M3U));server.start();
            IptvSource s=source(server.url("/list").toString(),Collections.emptyMap());
            assertEquals(SourceException.Kind.EMPTY_PLAYLIST,failure(new PlaylistClient(),s).kind);
            assertEquals(SourceException.Kind.INVALID_PLAYLIST,failure(new PlaylistClient(),s).kind);
            assertEquals(SourceException.Kind.TOO_LARGE,failure(new PlaylistClient(new OkHttpClient(),16),s).kind);
        }
    }
    @Test public void redirectLimitAndUnsupportedType()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            for(int i=0;i<6;i++)server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location","/loop"));
            server.start();PlaylistClient c=new PlaylistClient();
            assertEquals(SourceException.Kind.REDIRECT,failure(c,source(server.url("/loop").toString(),Collections.emptyMap())).kind);
            assertEquals(6,server.getRequestCount());
            assertEquals(SourceException.Kind.INVALID_SOURCE,failure(c,new IptvSource("x",IptvSource.Type.XTREAM,"",server.url("/").toString(),Collections.emptyMap())).kind);
        }
    }
}
