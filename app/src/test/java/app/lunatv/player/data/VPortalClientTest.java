package app.lunatv.player.data;
import app.lunatv.player.model.*;
import okhttp3.mockwebserver.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
public class VPortalClientTest {
    private static SourceConfiguration config(MockWebServer s)throws Exception{return VPortalLink.parse("portal::[key:synthetic-only]"+s.url("/api/v1/")).configuration("library","Library");}
    private static MockResponse reply(String text){return new MockResponse().setBody(text);}
    @Test public void nestedCatalogueAndFreshPlayback()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"id\":\"films\",\"title\":\"Films\",\"request\":{\"cmd\":\"list\",\"id\":1}}]}"));
            s.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"id\":1,\"title\":\"Film\",\"request\":{\"cmd\":\"play\",\"id\":1}},{\"type\":\"multistream\",\"id\":2,\"title\":\"Show\",\"request\":{\"cmd\":\"show\",\"id\":2}}]}"));
            VPortalClient c=new VPortalClient(config(s));VPortalClient.Catalogue catalogue=c.catalogue();
            assertEquals(1,catalogue.movies.size());assertEquals(1,catalogue.series.size());assertEquals(1,catalogue.categories.size());assertEquals("",catalogue.movies.get(0).url);
            JSONObject body=new JSONObject(s.takeRequest().getBody().readUtf8());assertEquals("synthetic-only",body.getString("key"));assertEquals("LunaTV",body.getString("app"));s.takeRequest();
            s.enqueue(reply("{\"type\":\"stream\",\"url\":\"https://example.test/film.mp4?t=1\"}"));
            s.enqueue(reply("{\"type\":\"stream\",\"variants\":{\"HD\":\"https://example.test/film.mp4?t=2\"}}"));
            assertTrue(c.resolve(catalogue.movies.get(0).command).endsWith("t=1"));assertTrue(c.resolve(catalogue.movies.get(0).command).endsWith("t=2"));
        }
    }
    @Test public void directLinksAreReloadedFromContainer()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"stream\",\"id\":1,\"title\":\"Film\",\"url\":\"https://example.test/old.mp4\"}]}"));
            VPortalClient c=new VPortalClient(config(s));MediaEntry film=c.catalogue().movies.get(0);assertFalse(film.command.contains("old.mp4"));
            s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"stream\",\"id\":1,\"title\":\"Film\",\"url\":\"https://example.test/new.mp4\"}]}"));
            assertEquals("https://example.test/new.mp4",c.resolve(film.command));
        }
    }
    @Test public void redirectsAndCyclesFailSafely()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(new MockResponse().setResponseCode(302).addHeader("Location","https://example.test/leak"));
            assertEquals(SourceException.Kind.REDIRECT,assertThrows(SourceException.class,()->new VPortalClient(config(s)).catalogue()).kind);
            s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Loop\",\"request\":{\"cmd\":\"loop\"}}]}"));
            s.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"category\",\"title\":\"Loop\",\"request\":{\"cmd\":\"loop\"}}]}"));
            assertEquals(SourceException.Kind.INCOMPLETE_CATALOGUE,assertThrows(SourceException.class,()->new VPortalClient(config(s)).catalogue()).kind);
        }
    }
    @Test public void seasonPageExpandsEpisodes()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"multistream\",\"items\":[{\"type\":\"stream\",\"title\":\"Episode\",\"season\":2,\"request\":{\"cmd\":\"play\",\"id\":1}}]}"));
            MediaEntry e=new VPortalClient(config(s)).episodes("{\"cmd\":\"show\"}","show-id").episodes.get(0);
            assertEquals("show-id",e.seriesId);assertEquals(2,e.season);assertEquals(1,e.episode);
        }
    }
}
