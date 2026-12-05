package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import java.util.Collections;
import static org.junit.Assert.*;

public class StalkerClientTest {
    private static final String MAC="02:00:00:00:00:01";
    private static MockResponse reply(String text){return new MockResponse().setBody(text);}
    private static void login(MockWebServer s,String token){
        s.enqueue(reply("{\"js\":{\"token\":\""+token+"\"}}"));
        s.enqueue(reply("{\"js\":{\"id\":1}}"));
    }
    private static void genres(MockWebServer s){s.enqueue(reply("{\"js\":[{\"id\":\"2\",\"title\":\"News\"}]}"));}
    private static String row(int id){return "{\"id\":"+id+",\"name\":\"Demo "+id+"\",\"tv_genre_id\":\"2\",\"cmd\":\"ffmpeg http://localhost/ch/"+id+"\",\"tv_archive_duration\":3}";}
    private static MockResponse page(int total,String rows){return reply("{\"js\":{\"total_items\":"+total+",\"max_page_items\":1,\"data\":["+rows+"]}}");}
    private static IptvSource source(MockWebServer s,String path){return new IptvSource("test-source",IptvSource.Type.STALKER,"Test",s.url(path).toString(),Collections.emptyMap());}
    private static StalkerClient client(IptvSource s)throws Exception{return new StalkerClient(s,MAC,StalkerClient.CatalogueMode.PAGED);}
    private static RecordedRequest action(MockWebServer server,String action)throws Exception{
        RecordedRequest r=server.takeRequest();assertEquals(action,r.getRequestUrl().queryParameter("action"));return r;
    }
    @Test public void archiveUsesPortalProgrammeIdAndFreshLink()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"programme_7\",\"ch_id\":\"7\",\"start_timestamp\":1699992800,\"stop_timestamp\":1699996400,\"mark_archive\":1}]}}"));
            server.enqueue(reply("{\"js\":{\"cmd\":\"auto https://example.test/archive.ts?t=1\"}}"));
            server.start();IptvSource source=source(server,"/");StalkerClient c=client(source);
            app.lunatv.player.model.Channel channel=new app.lunatv.player.model.Channel("Demo","","","","","7","","stalker","",2,Collections.emptyMap(),Collections.singletonMap("source_id",source.id));
            assertEquals("https://example.test/archive.ts?t=1",c.resolveArchive(source,channel,1699992800000L,1699996400000L));
            action(server,"handshake");action(server,"get_profile");RecordedRequest epg=action(server,"get_simple_data_table");
            assertEquals("epg",epg.getRequestUrl().queryParameter("type"));assertEquals("7",epg.getRequestUrl().queryParameter("ch_id"));assertTrue(epg.getHeader("Cookie").contains("timezone=UTC"));
            RecordedRequest link=action(server,"create_link");assertEquals("tv_archive",link.getRequestUrl().queryParameter("type"));assertEquals("auto /media/programme_7.mpg",link.getRequestUrl().queryParameter("cmd"));
        }
    }
    @Test public void archiveRejectsAmbiguousProgrammeIds()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(reply("{\"js\":{\"total_items\":2,\"data\":[{\"id\":\"one_7\",\"ch_id\":\"7\",\"start_timestamp\":1699992800,\"stop_timestamp\":1699996400,\"mark_archive\":1},{\"id\":\"two_7\",\"ch_id\":\"7\",\"start_timestamp\":1699992800,\"stop_timestamp\":1699996400,\"mark_archive\":1}]}}"));
            server.start();IptvSource source=source(server,"/");StalkerClient c=client(source);
            app.lunatv.player.model.Channel channel=new app.lunatv.player.model.Channel("Demo","","","","","7","","stalker","",2,Collections.emptyMap(),Collections.singletonMap("source_id",source.id));
            assertEquals(SourceException.Kind.INVALID_RESPONSE,assertThrows(SourceException.class,()->c.resolveArchive(source,channel,1699992800000L,1699996400000L)).kind);assertEquals(3,server.getRequestCount());
        }
    }
    @Test public void seriesSeasonsAndEpisodeLinkParameters()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(reply("{\"js\":[{\"id\":\"c\",\"title\":\"Shows\"}]}"));
            server.enqueue(page(1,"{\"id\":\"show\",\"name\":\"Show\"}"));
            server.enqueue(page(1,"{\"id\":\"season-id\",\"name\":\"Season 2\",\"cmd\":\"ffmpeg /season/2\",\"series\":[1,2]}"));
            server.enqueue(reply("{\"js\":{\"cmd\":\"https://example.test/episode.mp4\"}}"));
            server.start();IptvSource source=source(server,"/");StalkerClient c=client(source);
            assertEquals(1,c.seriesCategories(source).size());assertEquals("show",c.series(source).get(0).id);
            java.util.List<app.lunatv.player.model.MediaEntry> episodes=c.episodes(source,"show");
            assertEquals(2,episodes.size());assertEquals(2,episodes.get(1).season);assertEquals(2,episodes.get(1).episode);
            assertEquals("show",episodes.get(1).seriesId);assertNotEquals(episodes.get(0).id,episodes.get(1).id);
            c.resolveMedia(source,episodes.get(1).command,episodes.get(1).episode);
            action(server,"handshake");action(server,"get_profile");action(server,"get_categories");
            assertEquals("series",action(server,"get_ordered_list").getRequestUrl().queryParameter("type"));
            assertEquals("show",action(server,"get_ordered_list").getRequestUrl().queryParameter("movie_id"));
            assertEquals("2",action(server,"create_link").getRequestUrl().queryParameter("series"));
        }
    }
    @Test public void incompleteSeasonsAreRejected()throws Exception{
        assertThrows(org.json.JSONException.class,()->StalkerParser.seriesEpisodes("{\"js\":{\"data\":[{\"id\":1,\"name\":\"Unknown\",\"cmd\":\"x\",\"series\":[1]}]}}","show"));
    }
    @Test public void moviesResolveFreshLinksWithoutExposingSessionToStreams()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(reply("{\"js\":[{\"id\":\"c\",\"title\":\"Films\"}]}"));
            server.enqueue(page(1,"{\"id\":1,\"name\":\"Film\",\"cmd\":\"ffmpeg /vod/1\"}"));
            server.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/film.mp4?t=1\"}}"));
            server.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/film.mp4?t=2\"}}"));
            server.start();IptvSource source=source(server,"/");StalkerClient c=client(source);
            assertEquals(1,c.movieCategories(source).size());
            app.lunatv.player.model.MediaEntry film=c.movies(source).get(0);
            assertEquals("",film.url);assertEquals("ffmpeg /vod/1",film.command);
            assertTrue(c.resolveMovie(source,film.command).endsWith("t=1"));
            assertTrue(c.resolveMovie(source,film.command).endsWith("t=2"));
            action(server,"handshake");action(server,"get_profile");
            assertEquals("vod",action(server,"get_categories").getRequestUrl().queryParameter("type"));
            assertEquals("vod",action(server,"get_ordered_list").getRequestUrl().queryParameter("type"));
            assertEquals(film.command,action(server,"create_link").getRequestUrl().queryParameter("cmd"));
            action(server,"create_link");
        }
    }
    @Test public void handshakeProfilePagingAndFreshLink()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");genres(server);server.enqueue(page(2,row(1)));server.enqueue(page(2,row(2)));
            server.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/one.ts?t=1\"}}"));
            server.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/one.ts?t=2\"}}"));
            server.start();IptvSource source=source(server,"/stalker_portal/server/load.php");StalkerClient c=client(source);
            Playlist p=c.fetch(source);assertEquals(2,p.channels.size());Channel ch=p.channels.get(0);
            assertEquals("",ch.url);assertEquals("News",ch.group);assertEquals(3,ch.catchupDays);
            assertEquals("https://example.test/one.ts?t=1",c.resolve(source,ch));
            assertEquals("https://example.test/one.ts?t=2",c.resolve(source,ch));
            RecordedRequest h=action(server,"handshake");assertEquals("/stalker_portal/server/load.php",h.getRequestUrl().encodedPath());
            assertEquals("mac=02%3A00%3A00%3A00%3A00%3A01",h.getHeader("Cookie"));assertNull(h.getHeader("Authorization"));
            assertEquals("Bearer synthetic",action(server,"get_profile").getHeader("Authorization"));
            action(server,"get_genres");
            assertEquals("1",action(server,"get_ordered_list").getRequestUrl().queryParameter("p"));
            assertEquals("2",action(server,"get_ordered_list").getRequestUrl().queryParameter("p"));
            assertEquals(ch.attributes.get("stalker_cmd"),action(server,"create_link").getRequestUrl().queryParameter("cmd"));
            action(server,"create_link");
        }
    }
    @Test public void sessionRefreshIsBounded()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"old");server.enqueue(new MockResponse().setResponseCode(401));
            login(server,"new");genres(server);server.enqueue(page(1,row(1)));server.start();
            IptvSource s=source(server,"/");assertEquals(1,client(s).fetch(s).channels.size());
            action(server,"handshake");action(server,"get_profile");
            assertEquals("Bearer old",action(server,"get_genres").getHeader("Authorization"));
            action(server,"handshake");action(server,"get_profile");
            assertEquals("Bearer new",action(server,"get_genres").getHeader("Authorization"));action(server,"get_ordered_list");
        }
    }
    @Test public void secondAuthenticationFailureStops()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"old");server.enqueue(new MockResponse().setResponseCode(403));
            login(server,"new");server.enqueue(new MockResponse().setResponseCode(403));server.start();
            IptvSource s=source(server,"/");try{client(s).fetch(s);fail();}
            catch(SourceException e){assertEquals(SourceException.Kind.AUTHENTICATION,e.kind);}
            assertEquals(6,server.getRequestCount());
        }
    }
    @Test public void duplicatePageNeverReturnsPartialCatalogue()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"t");genres(server);server.enqueue(page(2,row(1)));server.enqueue(page(2,row(1)));server.start();
            IptvSource s=source(server,"/");try{client(s).fetch(s);fail();}
            catch(SourceException e){assertEquals(SourceException.Kind.INCOMPLETE_CATALOGUE,e.kind);}
        }
    }
    @Test public void allModeAndSourceIsolation()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"t");genres(server);server.enqueue(page(2,row(1)+","+row(2)));server.start();
            IptvSource s=source(server,"/c/");StalkerClient c=new StalkerClient(s,MAC,StalkerClient.CatalogueMode.ALL);
            assertEquals(2,c.fetch(s).channels.size());
            try{c.resolve(s,new Channel("Other","","","",""));fail();}
            catch(SourceException e){assertEquals(SourceException.Kind.INVALID_SOURCE,e.kind);}
            action(server,"handshake");action(server,"get_profile");action(server,"get_genres");
            assertEquals("/c/portal.php",action(server,"get_all_channels").getRequestUrl().encodedPath());
            assertEquals(4,server.getRequestCount());
        }
    }
    @Test public void browserPathFallsBackOnNonJsonHandshakeBeforeAuthorization()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("<html>Browser entry</html>"));login(server,"synthetic");genres(server);server.enqueue(page(1,row(1)));server.start();
            IptvSource s=source(server,"/c/");assertEquals(1,client(s).fetch(s).channels.size());
            RecordedRequest first=action(server,"handshake"),second=action(server,"handshake");assertEquals("/c/portal.php",first.getRequestUrl().encodedPath());assertEquals("/portal.php",second.getRequestUrl().encodedPath());assertNull(second.getHeader("Authorization"));
            assertEquals("/portal.php",action(server,"get_profile").getRequestUrl().encodedPath());action(server,"get_genres");assertEquals("/portal.php",action(server,"get_ordered_list").getRequestUrl().encodedPath());
        }
    }
    @Test public void failedHttp200PageRetriesSameIndexBeforeMovingOn()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");genres(server);server.enqueue(page(3,row(1)));server.enqueue(reply("<html>temporary response</html>"));server.enqueue(page(3,row(2)));server.enqueue(page(3,row(3)));server.start();
            IptvSource s=source(server,"/");assertEquals(3,client(s).fetch(s).channels.size());action(server,"handshake");action(server,"get_profile");action(server,"get_genres");
            for(String p:new String[]{"1","2","2","3"})assertEquals(p,action(server,"get_ordered_list").getRequestUrl().queryParameter("p"));
            assertEquals(7,server.getRequestCount());
        }
    }
    @Test public void mediaRetriesAreBoundedAndDoNotPublishPartialCatalogue()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(page(2,"{\"id\":1,\"name\":\"Film 1\",\"cmd\":\"ffmpeg /1\"}"));
            for(int i=0;i<3;i++)server.enqueue(reply("<html>invalid</html>"));server.start();
            IptvSource s=source(server,"/");SourceException failure=assertThrows(SourceException.class,()->client(s).movies(s));assertEquals(SourceException.Kind.INVALID_RESPONSE,failure.kind);assertEquals(200,failure.status);action(server,"handshake");action(server,"get_profile");
            for(String p:new String[]{"1","2","2","2"})assertEquals(p,action(server,"get_ordered_list").getRequestUrl().queryParameter("p"));assertEquals(6,server.getRequestCount());
        }
    }
    @Test public void rawQuotedControlRepairPreservesValuesAndDoesNotInventStructure()throws Exception{
        String raw="{\"js\":{\"name\":\"a"+'\n'+"b"+'\t'+"c\",\"path\":\"x\\\\y\"}}";
        String fixed=StalkerClient.escapeRawStringControls(raw);assertNotEquals(raw,fixed);
        org.json.JSONObject value=new org.json.JSONObject(fixed).getJSONObject("js");assertEquals("a\nb\tc",value.getString("name"));assertEquals("x\\y",value.getString("path"));
        String normal="{\"js\":[]}";assertSame(normal,StalkerClient.escapeRawStringControls(normal));String html="<html>bad</html>";assertSame(html,StalkerClient.escapeRawStringControls(html));assertEquals("markup",StalkerClient.responseShape(html));assertEquals("object",StalkerClient.responseShape(raw));
        String broken="{\"js\":\"a"+'\n';assertThrows(org.json.JSONException.class,()->new org.json.JSONObject(StalkerClient.escapeRawStringControls(broken)));
    }
    @Test public void preferredPagingFallsBackToAllChannels()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");genres(server);server.enqueue(reply("{\"js\":{}}"));server.enqueue(page(2,row(1)+","+row(2)));server.start();
            IptvSource s=source(server,"/");assertEquals(2,client(s).fetch(s).channels.size());action(server,"handshake");action(server,"get_profile");action(server,"get_genres");action(server,"get_ordered_list");action(server,"get_all_channels");
        }
    }
    @Test public void rejectedBothWildcardStrategiesScanEveryGenre()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(reply("{\"js\":[{\"id\":\"2\",\"title\":\"News\"},{\"id\":\"3\",\"title\":\"Music\"}]}"));server.enqueue(page(0,""));server.enqueue(new MockResponse().setResponseCode(404));server.enqueue(page(2,row(1)));server.enqueue(page(2,row(2)));server.enqueue(page(1,row(3).replace("tv_genre_id\":\"2","tv_genre_id\":\"3")));server.start();
            IptvSource s=source(server,"/");Playlist p=client(s).fetch(s);assertEquals(3,p.channels.size());assertEquals("Music",p.channels.get(2).group);
            action(server,"handshake");action(server,"get_profile");action(server,"get_genres");assertEquals("*",action(server,"get_ordered_list").getRequestUrl().queryParameter("genre"));action(server,"get_all_channels");assertEquals("2",action(server,"get_ordered_list").getRequestUrl().queryParameter("genre"));assertEquals("2",action(server,"get_ordered_list").getRequestUrl().queryParameter("p"));assertEquals("3",action(server,"get_ordered_list").getRequestUrl().queryParameter("genre"));
        }
    }
    @Test public void browserPathDoesNotTryOtherEndpointsAfterExplicitDenial()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setResponseCode(403));server.start();IptvSource s=source(server,"/c/");assertEquals(SourceException.Kind.AUTHENTICATION,assertThrows(SourceException.class,()->client(s).fetch(s)).kind);assertEquals(1,server.getRequestCount());
        }
    }
    @Test public void redirectsDoNotForwardIdentity()throws Exception{
        try(MockWebServer server=new MockWebServer();MockWebServer other=new MockWebServer()){
            other.start();server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location",other.url("/").toString()));server.start();
            IptvSource s=source(server,"/");try{client(s).fetch(s);fail();}
            catch(SourceException e){assertEquals(SourceException.Kind.REDIRECT,e.kind);assertFalse(e.toString().contains(MAC));}
            assertEquals(0,other.getRequestCount());
        }
    }
    @Test public void emptyOrDeniedProfileStopsBeforeCatalogue()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("{\"js\":{\"token\":\"secret\"}}"));server.enqueue(reply("{\"js\":{\"blocked\":1}}"));server.start();
            IptvSource s=source(server,"/");try{client(s).fetch(s);fail();}
            catch(SourceException e){assertEquals(SourceException.Kind.AUTHENTICATION,e.kind);assertFalse(e.toString().contains("secret"));}
            assertEquals(2,server.getRequestCount());
        }
    }

    @Test public void wildcardRejectedOrEmptyFallsBackToCompleteCategoryPaging()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");
            server.enqueue(new MockResponse().setResponseCode(400));
            server.enqueue(page(2,"{\"id\":1,\"name\":\"Film 1\",\"cmd\":\"ffmpeg /1\"}"));
            server.enqueue(page(2,"{\"id\":2,\"name\":\"Film 2\",\"cmd\":\"ffmpeg /2\"}"));
            server.enqueue(page(1,"{\"id\":3,\"name\":\"Film 3\",\"cmd\":\"ffmpeg /3\"}"));
            server.enqueue(page(0,""));
            server.enqueue(page(1,"{\"id\":\"show1\",\"name\":\"Show 1\"}"));
            server.enqueue(page(1,"{\"id\":\"show2\",\"name\":\"Show 2\"}"));
            server.start();IptvSource s=source(server,"/");StalkerClient c=client(s);
            java.util.List<app.lunatv.player.model.ProviderCategory> categories=java.util.Arrays.asList(
                new app.lunatv.player.model.ProviderCategory("a","A",""),new app.lunatv.player.model.ProviderCategory("b","B",""));
            java.util.List<app.lunatv.player.model.MediaEntry> films=c.movies(s,categories);
            assertEquals(3,films.size());assertEquals("a",films.get(1).categoryId);assertEquals("b",films.get(2).categoryId);
            assertEquals(2,c.series(s,categories).size());
            action(server,"handshake");action(server,"get_profile");
            assertEquals("*",action(server,"get_ordered_list").getRequestUrl().queryParameter("category"));
            assertEquals("a",action(server,"get_ordered_list").getRequestUrl().queryParameter("category"));
            assertEquals("2",action(server,"get_ordered_list").getRequestUrl().queryParameter("p"));
            assertEquals("b",action(server,"get_ordered_list").getRequestUrl().queryParameter("category"));
            assertEquals("*",action(server,"get_ordered_list").getRequestUrl().queryParameter("category"));
            assertEquals("a",action(server,"get_ordered_list").getRequestUrl().queryParameter("category"));
            assertEquals("b",action(server,"get_ordered_list").getRequestUrl().queryParameter("category"));
        }
    }
    @Test public void importCollectorContinuesAfterBrokenCategoryButReportsIncomplete()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(page(0,""));server.enqueue(reply("{\"js\":{}}"));server.enqueue(page(1,"{\"id\":1,\"name\":\"One\",\"cmd\":\"ffmpeg /1\"}"));server.start();
            IptvSource s=source(server,"/");StalkerClient c=client(s);java.util.List<app.lunatv.player.model.ProviderCategory> categories=java.util.Arrays.asList(new app.lunatv.player.model.ProviderCategory("a","A",""),new app.lunatv.player.model.ProviderCategory("b","B",""));
            java.util.Map<String,app.lunatv.player.model.MediaEntry> verified=new java.util.LinkedHashMap<>();
            assertEquals(SourceException.Kind.INVALID_RESPONSE,assertThrows(SourceException.class,()->c.importMedia(s,false,categories,verified)).kind);assertEquals(1,verified.size());assertEquals("b",verified.get("1").categoryId);assertEquals(5,server.getRequestCount());
        }
    }
    @Test public void serviceImportFetchesFourPagesConcurrentlyAndKeepsProviderOrder()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            java.util.concurrent.CountDownLatch batch=new java.util.concurrent.CountDownLatch(4);
            java.util.concurrent.atomic.AtomicInteger overlapping=new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger maximum=new java.util.concurrent.atomic.AtomicInteger();
            server.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){
                @Override public MockResponse dispatch(RecordedRequest r)throws InterruptedException{
                    String action=r.getRequestUrl().queryParameter("action");
                    if("handshake".equals(action))return reply("{\"js\":{\"token\":\"synthetic\"}}");
                    if("get_profile".equals(action))return reply("{\"js\":{\"id\":1}}");
                    if("get_genres".equals(action))return reply("{\"js\":[]}");
                    if(!"Bearer synthetic".equals(r.getHeader("Authorization")))return new MockResponse().setResponseCode(401);
                    int p=Integer.parseInt(r.getRequestUrl().queryParameter("p"));
                    if(p>1&&p<=5){
                        int active=overlapping.incrementAndGet();maximum.accumulateAndGet(active,Math::max);batch.countDown();
                        try{if(!batch.await(4,java.util.concurrent.TimeUnit.SECONDS))return new MockResponse().setResponseCode(503);}
                        finally{overlapping.decrementAndGet();}
                    }
                    return page(7,row(p));
                }
            });
            server.start();IptvSource s=source(server,"/");java.util.Map<String,Channel> verified=new java.util.LinkedHashMap<>();
            Playlist result=client(s).fetch(s,verified);
            assertEquals(7,result.channels.size());assertEquals(7,verified.size());assertEquals(4,maximum.get());
            for(int i=0;i<7;i++)assertEquals(Integer.toString(i+1),result.channels.get(i).providerId);
            assertEquals(10,server.getRequestCount());
        }
    }
    @Test public void parallelMediaRetriesOnlyFailedPageAndContinuesSerially()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            java.util.concurrent.atomic.AtomicInteger third=new java.util.concurrent.atomic.AtomicInteger();
            server.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){
                @Override public MockResponse dispatch(RecordedRequest r){
                    String action=r.getRequestUrl().queryParameter("action");
                    if("handshake".equals(action))return reply("{\"js\":{\"token\":\"synthetic\"}}");
                    if("get_profile".equals(action))return reply("{\"js\":{\"id\":1}}");
                    int p=Integer.parseInt(r.getRequestUrl().queryParameter("p"));
                    if(p==3&&third.incrementAndGet()==1)return reply("<html>temporary</html>");
                    return page(7,"{\"id\":"+p+",\"name\":\"Film "+p+"\",\"cmd\":\"ffmpeg /"+p+"\"}");
                }
            });server.start();
            IptvSource s=source(server,"/");java.util.Map<String,app.lunatv.player.model.MediaEntry> verified=new java.util.LinkedHashMap<>();
            java.util.List<app.lunatv.player.model.MediaEntry> result=client(s).importMedia(s,false,Collections.emptyList(),verified);
            assertEquals(7,result.size());assertEquals(7,verified.size());assertEquals(2,third.get());assertEquals(10,server.getRequestCount());
            java.util.Map<String,Integer> counts=new java.util.HashMap<>();
            for(int i=0;i<10;i++){RecordedRequest req=server.takeRequest();String p=req.getRequestUrl().queryParameter("p");if(p!=null)counts.put(p,counts.getOrDefault(p,0)+1);}
            for(int i=1;i<=7;i++){assertEquals(Integer.valueOf(i==3?2:1),counts.get(Integer.toString(i)));assertEquals(Integer.toString(i),result.get(i-1).id);}
        }
    }
    @Test public void failedCategoryNeverReturnsPartialMediaCatalogue()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            login(server,"synthetic");server.enqueue(page(0,""));
            server.enqueue(page(1,"{\"id\":1,\"name\":\"One\",\"cmd\":\"ffmpeg /1\"}"));
            server.enqueue(new MockResponse().setResponseCode(503));
            server.start();IptvSource s=source(server,"/");StalkerClient c=client(s);
            java.util.List<app.lunatv.player.model.ProviderCategory> categories=java.util.Arrays.asList(
                new app.lunatv.player.model.ProviderCategory("a","A",""),new app.lunatv.player.model.ProviderCategory("b","B",""));
            assertEquals(SourceException.Kind.HTTP,assertThrows(SourceException.class,()->c.movies(s,categories)).kind);
            assertEquals(5,server.getRequestCount());
        }
    }
}
