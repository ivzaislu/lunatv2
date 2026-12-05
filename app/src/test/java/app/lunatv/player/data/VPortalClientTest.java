package app.lunatv.player.data;
import app.lunatv.player.model.*;
import okhttp3.mockwebserver.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
public class VPortalClientTest {
    private static SourceConfiguration config(MockWebServer s)throws Exception{return VPortalLink.parse("portal::[key:synthetic-only]"+s.url("/api/v1/")).configuration("library","Library");}
    private static MockResponse reply(String text){return new MockResponse().setBody(text);}
    @Test public void searchCursorPaginatesAndInheritsOptionalMetadata()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"category\",\"year\":2020,\"duration\":\"45 min\",\"items\":[{\"type\":\"stream\",\"fid\":1,\"title\":\"One\",\"year\":2024,\"request\":{\"cmd\":\"play\",\"fid\":1}},{\"type\":\"next\",\"request\":{\"offset\":1}}]}"));
            VPortalClient.SectionCursor cursor=new VPortalClient(config(s)).searchCursor("test");MediaEntry first=cursor.next().movies.get(0);
            assertTrue(cursor.hasMore());assertEquals("2024",first.metadata.get("year"));assertEquals("45 min",first.metadata.get("duration"));
            s.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"multistream\",\"fid\":2,\"title\":\"Show\",\"request\":{\"cmd\":\"show\",\"fid\":2}}]}"));
            assertEquals(1,cursor.next().series.size());assertFalse(cursor.hasMore());s.takeRequest();
            JSONObject next=new JSONObject(s.takeRequest().getBody().readUtf8());assertEquals("search",next.getString("cmd"));assertEquals("test",next.getString("query"));assertEquals(1,next.getInt("offset"));
        }
    }
    @Test public void cursorStopsAfterOneProviderPage()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Films\",\"request\":{\"cmd\":\"flicks\",\"fid\":1}}]}"));
            VPortalClient client=new VPortalClient(config(s));VPortalClient.SectionCursor cursor=client.sectionCursor(client.sections().get(0));
            s.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"One\",\"fid\":1,\"request\":{\"cmd\":\"play\",\"fid\":1}},{\"type\":\"next\",\"request\":{\"offset\":1}}]}"));
            assertEquals(1,cursor.next().movies.size());assertTrue(cursor.hasMore());assertEquals(2,s.getRequestCount());
            s.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"Two\",\"fid\":2,\"request\":{\"cmd\":\"play\",\"fid\":2}}]}"));
            assertEquals(1,cursor.next().movies.size());assertFalse(cursor.hasMore());assertEquals(3,s.getRequestCount());
        }
    }
    @Test public void discoversSectionsWithoutFetchingTheirContent()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Films\",\"request\":{\"cmd\":\"flicks\",\"fid\":1}},{\"type\":\"category\",\"title\":\"Shows\",\"request\":{\"cmd\":\"flicks\",\"fid\":2}}]}"));
            VPortalClient client=new VPortalClient(config(s));java.util.List<VPortalClient.Section> sections=client.sections();
            assertEquals(2,sections.size());assertEquals(1,s.getRequestCount());
            s.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"Film\",\"fid\":42,\"request\":{\"cmd\":\"play\",\"fid\":42}}]}"));
            VPortalClient.Catalogue catalogue=client.section(sections.get(0));assertEquals(1,catalogue.movies.size());
            assertEquals(sections.get(0).id,catalogue.movies.get(0).categoryId);
            s.takeRequest();assertEquals(1,new JSONObject(s.takeRequest().getBody().readUtf8()).getInt("fid"));assertEquals(2,s.getRequestCount());
        }
    }
    @Test public void providerFidIsStableAndArtworkUsesImg()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"stream\",\"fid\":42,\"title\":\"Old title\",\"img\":\"https://example.test/poster.jpg\",\"request\":{\"cmd\":\"play\",\"fid\":42}}]}"));
            MediaEntry first=new VPortalClient(config(s)).catalogue().movies.get(0);
            s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"stream\",\"fid\":42,\"title\":\"New title\",\"request\":{\"cmd\":\"play\",\"fid\":42,\"nonce\":2}}]}"));
            assertEquals(first.id,new VPortalClient(config(s)).catalogue().movies.get(0).id);
            assertEquals("https://example.test/poster.jpg",first.poster);
            assertEquals(300,new JSONObject(s.takeRequest().getBody().readUtf8()).getInt("limit"));
        }
    }
    @Test public void accessValidationOnlyRequestsRoot()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Large\",\"request\":{\"cmd\":\"flicks\",\"fid\":1}}]}"));
            new VPortalClient(config(s)).validateAccess();assertEquals(1,s.getRequestCount());
        }
    }
    @Test public void sectionPickerAcceptsRootWithDirectTitlesAndNextPage()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();server.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"stream\",\"fid\":1,\"title\":\"Film\",\"request\":{\"cmd\":\"play\"}},{\"type\":\"category\",\"title\":\"Shows\",\"request\":{\"cmd\":\"list\"}},{\"type\":\"next\",\"request\":{\"offset\":2}}]}"));
            java.util.List<VPortalClient.Section> sections=new VPortalClient(config(server)).sections();assertEquals(1,sections.size());assertEquals("Shows",sections.get(0).name);
        }
    }
    @Test public void malformedResponseRetainsHttpStatusWithoutLeakingBody()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();server.enqueue(reply("<html>synthetic-private-body</html>"));SourceException ex=assertThrows(SourceException.class,()->new VPortalClient(config(server)).validateAccess());assertEquals(SourceException.Kind.INVALID_RESPONSE,ex.kind);assertEquals(200,ex.status);assertFalse(ex.toString().contains("synthetic-private-body"));
        }
    }
    @Test public void largeProviderPageLimitDoesNotAbortCatalogueBeforeFetchingSection()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();server.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Films\",\"request\":{\"cmd\":\"list\",\"fid\":7,\"limit\":1000}}]}"));
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"fid\":1,\"title\":\"Film 1\",\"request\":{\"cmd\":\"play\"}},{\"type\":\"next\",\"request\":{\"limit\":1000}}]}"));
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"fid\":2,\"title\":\"Film 2\",\"request\":{\"cmd\":\"play\"}}]}"));
            assertEquals(2,new VPortalClient(config(server)).catalogue().movies.size());server.takeRequest();
            JSONObject first=new JSONObject(server.takeRequest().getBody().readUtf8()),next=new JSONObject(server.takeRequest().getBody().readUtf8());
            assertEquals(300,first.getInt("limit"));assertEquals(300,next.getInt("limit"));assertEquals(7,next.getInt("fid"));assertEquals(1,next.getInt("offset"));
        }
    }
    @Test public void zeroAndUnboundedProviderLimitsAreNormalizedForSectionCursor()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();server.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Films\",\"request\":{\"cmd\":\"list\",\"limit\":0}},{\"type\":\"category\",\"title\":\"Shows\",\"request\":{\"cmd\":\"shows\",\"limit\":-1}}]}"));
            VPortalClient c=new VPortalClient(config(server));java.util.List<VPortalClient.Section> sections=c.sections();
            for(VPortalClient.Section section:sections){server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"fid\":1,\"title\":\"Film\",\"request\":{\"cmd\":\"play\"}}]}"));assertEquals(1,c.sectionCursor(section).next().movies.size());}
            server.takeRequest();for(int i=0;i<2;i++)assertEquals(300,new JSONObject(server.takeRequest().getBody().readUtf8()).getInt("limit"));
        }
    }
    @Test public void paginationPreservesRouteAndRequiresProgress()throws Exception{
        JSONObject current=new JSONObject("{\"cmd\":\"list\",\"id\":7,\"offset\":10}");
        JSONObject next=VPortalClient.nextRequest(current,new JSONObject("{\"offset\":12}"),2);
        assertEquals(7,next.getInt("id"));assertEquals(12,next.getInt("offset"));assertEquals(10,current.getInt("offset"));
        assertThrows(SourceException.class,()->VPortalClient.nextRequest(current,new JSONObject("{\"offset\":9}"),2));
        assertThrows(SourceException.class,()->VPortalClient.nextRequest(current,new JSONObject("{\"offset\":12,\"id\":8}"),2));
        assertThrows(SourceException.class,()->VPortalClient.nextRequest(current,new JSONObject("{\"offset\":12.5}"),2));
        assertThrows(SourceException.class,()->VPortalClient.nextRequest(current,new JSONObject("{\"offset\":12}"),0));
    }
    @Test public void fallbackOffsetExcludesSearchRows()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"stream\",\"title\":\"One\",\"id\":1,\"url\":\"https://example.test/one.mp4\"},{\"type\":\"search\"},{\"type\":\"next\",\"request\":{\"limit\":10}}]}"));
            s.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"stream\",\"title\":\"Two\",\"id\":2,\"url\":\"https://example.test/two.mp4\"}]}"));
            assertEquals(2,new VPortalClient(config(s)).catalogue().movies.size());s.takeRequest();
            JSONObject next=new JSONObject(s.takeRequest().getBody().readUtf8());assertEquals(1,next.getInt("offset"));assertEquals(10,next.getInt("limit"));
        }
    }
    @Test public void interruptCancelsInFlightHttpCall()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            VPortalClient client=new VPortalClient(config(s));java.util.concurrent.atomic.AtomicReference<SourceException> error=new java.util.concurrent.atomic.AtomicReference<>();
            Thread worker=new Thread(()->{try{client.catalogue();}catch(SourceException ex){error.set(ex);}});
            worker.start();try{
                assertNotNull(s.takeRequest(5,java.util.concurrent.TimeUnit.SECONDS));worker.interrupt();worker.join(5000);
                assertFalse(worker.isAlive());assertNotNull(error.get());assertEquals(SourceException.Kind.CANCELLED,error.get().kind);
            }finally{worker.interrupt();worker.join(5000);}
        }
    }
    @Test public void nestedSeasonAndExplicitEpisodeNumbers()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"multistream\",\"items\":[{\"type\":\"category\",\"title\":\"Season 2\",\"request\":{\"cmd\":\"season\",\"id\":2}}]}"));
            s.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"Episode 7\",\"request\":{\"cmd\":\"play\",\"id\":7}},{\"type\":\"stream\",\"title\":\"Unnamed\",\"request\":{\"cmd\":\"play\",\"id\":8}}]}"));
            VPortalClient.Catalogue result=new VPortalClient(config(s)).episodes("{\"cmd\":\"show\"}","show");
            assertEquals(2,result.episodes.get(0).season);assertEquals(7,result.episodes.get(0).episode);assertEquals(8,result.episodes.get(1).episode);
        }
    }
    @Test public void qualityPreferenceChoosesUsableVariant()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();s.enqueue(reply("{\"type\":\"stream\",\"url\":\"https://example.test/auto.mp4\",\"variants\":{\"720p\":\"https://example.test/720.mp4\",\"1080p\":\"https://example.test/1080.mp4\",\"4K\":\"file:///invalid\"}}"));
            assertEquals("https://example.test/1080.mp4",new VPortalClient(config(s)).resolve("{\"request\":{\"cmd\":\"play\"}}",app.lunatv.player.playback.VodQuality.HIGHEST));
        }
    }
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
    @Test public void containerAgeIsNotLoweredByChildOrConfusedWithScore()throws Exception{try(MockWebServer server=new MockWebServer()){server.start();JSONObject stream=new JSONObject().put("type","stream").put("fid",1).put("title","Child").put("agelimit",6).put("rating",1).put("request",new JSONObject().put("cmd","play").put("fid",1));server.enqueue(reply(new JSONObject().put("type","category").put("agelimit",18).put("items",new org.json.JSONArray().put(stream)).toString()));MediaEntry movie=new VPortalClient(config(server)).searchCursor("test").next().movies.get(0);assertEquals(18,VodAge.minimum(movie,null));}}
}
