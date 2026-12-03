package app.lunatv.player.data;

import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import java.util.Collections;
import java.util.Arrays;
import static org.junit.Assert.*;

public class XtreamClientTest {
    private static final String ACCOUNT="{\"user_info\":{\"auth\":1,\"status\":\"Active\",\"allowed_output_formats\":[\"m3u8\",\"ts\"]},\"server_info\":{\"timezone\":\"Europe/Berlin\"}}";
    private static MockResponse reply(String body){return new MockResponse().setBody(body);}
    private static IptvSource source(MockWebServer server,String path){
        return new IptvSource("test",IptvSource.Type.XTREAM,"Test",server.url(path).toString(),Collections.emptyMap());
    }
    private static XtreamClient client(){return new XtreamClient("a+b","p&x",XtreamClient.Format.AUTO);}
    @Test public void fetchAuthenticatesAndLoadsLiveCatalogue()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply(ACCOUNT));server.enqueue(reply("[{\"category_id\":1,\"category_name\":\"News\"}]"));
            server.enqueue(reply("[{\"stream_id\":7,\"name\":\"Demo\",\"category_id\":1,\"tv_archive\":1,\"tv_archive_duration\":3}]"));
            server.start();Playlist p=client().fetch(source(server,"/prefix/player_api.php"));
            assertEquals(1,p.channels.size());assertEquals("News",p.channels.get(0).group);
            assertEquals(3,p.channels.get(0).catchupDays);assertTrue(p.channels.get(0).url.contains("/prefix/live/"));
            assertTrue(p.channels.get(0).url.endsWith("/7.ts"));assertEquals("Europe/Berlin",p.attributes.get("server_timezone"));
            assertTrue(p.epgUrls.get(0).contains("/prefix/xmltv.php?"));
            RecordedRequest a=server.takeRequest();assertEquals("/prefix/player_api.php",a.getRequestUrl().encodedPath());
            assertEquals("a+b",a.getRequestUrl().queryParameter("username"));assertEquals("p&x",a.getRequestUrl().queryParameter("password"));
            assertEquals("get_live_categories",server.takeRequest().getRequestUrl().queryParameter("action"));
            assertEquals("get_live_streams",server.takeRequest().getRequestUrl().queryParameter("action"));
        }
    }
    @Test public void rejectsInactiveWithoutFetchingCatalogue()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("{\"user_info\":{\"auth\":1,\"status\":\"Expired\"}}"));server.start();
            try{client().fetch(source(server,"/"));fail();}catch(SourceException e){assertEquals(SourceException.Kind.AUTHENTICATION,e.kind);}
            assertEquals(1,server.getRequestCount());
        }
    }
    @Test public void outputNegotiation()throws Exception{
        assertEquals("m3u8",XtreamClient.extension(XtreamClient.Format.AUTO,Arrays.asList("m3u8")));
        assertEquals("ts",XtreamClient.extension(XtreamClient.Format.AUTO,Arrays.asList("ts","m3u8")));
        assertEquals("m3u8",XtreamClient.extension(XtreamClient.Format.HLS,Collections.emptyList()));
        try{XtreamClient.extension(XtreamClient.Format.HLS,Arrays.asList("ts"));fail();}
        catch(SourceException e){assertEquals(SourceException.Kind.UNSUPPORTED_FORMAT,e.kind);}
    }
    @Test public void vodAndEpisodesUseProviderActions()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("[{\"category_id\":1,\"category_name\":\"Movies\"}]"));
            server.enqueue(reply("[{\"stream_id\":2,\"name\":\"Film\",\"container_extension\":\"mkv\"}]"));
            server.enqueue(reply("[{\"series_id\":3,\"name\":\"Show\"}]"));
            server.enqueue(reply("{\"episodes\":{\"1\":[{\"id\":4,\"title\":\"Pilot\",\"episode_num\":1}]}}"));
            server.start();IptvSource s=source(server,"/");XtreamClient c=client();
            assertEquals("Movies",c.movieCategories(s).get(0).name);
            assertTrue(c.movies(s).get(0).url.endsWith("/2.mkv"));assertEquals("3",c.series(s).get(0).id);
            assertTrue(c.episodes(s,"3").get(0).url.endsWith("/4.mp4"));
            assertEquals("get_vod_categories",server.takeRequest().getRequestUrl().queryParameter("action"));
            assertEquals("get_vod_streams",server.takeRequest().getRequestUrl().queryParameter("action"));
            assertEquals("get_series",server.takeRequest().getRequestUrl().queryParameter("action"));
            RecordedRequest episode=server.takeRequest();assertEquals("get_series_info",episode.getRequestUrl().queryParameter("action"));
            assertEquals("3",episode.getRequestUrl().queryParameter("series_id"));
        }
    }
    @Test public void redirectNeverLeaksCredentials()throws Exception{
        try(MockWebServer server=new MockWebServer();MockWebServer other=new MockWebServer()){
            other.start();server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location",other.url("/").toString()));server.start();
            try{client().account(source(server,"/"));fail();}catch(SourceException e){assertEquals(SourceException.Kind.REDIRECT,e.kind);assertFalse(e.toString().contains("p&x"));}
            assertEquals(0,other.getRequestCount());
        }
    }
    @Test public void invalidAndOversizedJsonAreSanitized()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("not JSON secret"));server.enqueue(reply(ACCOUNT));server.start();IptvSource s=source(server,"/");
            try{client().account(s);fail();}catch(SourceException e){assertEquals(SourceException.Kind.INVALID_RESPONSE,e.kind);assertNull(e.getCause());}
            try{new XtreamClient(new OkHttpClient(),"u","p",XtreamClient.Format.AUTO,10).account(s);fail();}
            catch(SourceException e){assertEquals(SourceException.Kind.TOO_LARGE,e.kind);}
        }
    }
    @Test public void rejectsEmptyLiveUpdate()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply(ACCOUNT));server.enqueue(reply("[]"));server.enqueue(reply("[]"));server.start();
            try{client().fetch(source(server,"/"));fail();}catch(SourceException e){assertEquals(SourceException.Kind.EMPTY_PLAYLIST,e.kind);}
        }
    }
}
