package app.lunatv.player.data;

import android.content.Context;
import app.lunatv.player.model.*;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.util.Collections;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class VodServiceTest {
    private static final String NAME="vod-service-test.db";
    private Context context;private ChannelDb db;private VodService vod;
    @Before public void setup(){context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());vod=new VodService(db);}
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private SourceConfiguration register(MockWebServer server,String id,IptvSource.Type type){
        SourceConfiguration config=new SourceConfiguration(new IptvSource(id,type,id,server.url("/").toString(),Collections.emptyMap()),"demo","synthetic","","AUTO","PAGED");
        db.register(config);return config;
    }
    private static MockResponse reply(String text){return new MockResponse().setBody(text);}
    @Test public void partialSectionDoesNotPruneUntilLastPage()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-only]"+server.url("/api/v1/")).configuration("v","Library");
            new SourceService(db).registerLibrary(config);String root="{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Films\",\"request\":{\"cmd\":\"flicks\",\"fid\":1}}]}";
            server.enqueue(reply(root));String section=vod.portalSections("v").get(0).id;
            MediaEntry stale=new MediaEntry(MediaEntry.Kind.MOVIE,"stale","Stale",section,"","","","","",0,0,"{\"request\":{\"cmd\":\"play\",\"fid\":999}}",Collections.emptyMap());
            db.vod().replaceSectionVerified(config,MediaEntry.Kind.MOVIE,section,Collections.singletonList(new ProviderCategory(section,"Films","")),Collections.singletonList(stale));
            server.enqueue(reply(root));VodService.SectionSession session=vod.openSection("v",MediaEntry.Kind.MOVIE,section);
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"One\",\"fid\":1,\"request\":{\"cmd\":\"play\",\"fid\":1}},{\"type\":\"next\",\"request\":{\"offset\":1}}]}"));
            assertTrue(session.page(0,1).more);assertNotNull(vod.item("v",MediaEntry.Kind.MOVIE,"","stale"));
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"Two\",\"fid\":2,\"request\":{\"cmd\":\"play\",\"fid\":2}}]}"));
            assertFalse(session.page(1,1).more);assertNull(vod.item("v",MediaEntry.Kind.MOVIE,"","stale"));
        }
    }
    @Test public void serverSearchReusesCachedIdentityAndPreservesProgressAndMetadata()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-only]"+server.url("/api/v1/")).configuration("v","Library");
            new SourceService(db).registerLibrary(config);String oldId=ChannelIdentity.digest("films/id:42");
            MediaEntry cached=new MediaEntry(MediaEntry.Kind.MOVIE,oldId,"Old","films","","","","","",0,0,"{\"request\":{\"cmd\":\"play\",\"fid\":42}}",Collections.emptyMap());
            db.vod().replaceCatalogue("v",MediaEntry.Kind.MOVIE,Collections.singletonList(new ProviderCategory("films","Films","")),Collections.singletonList(cached));
            vod.setFavorite("v",MediaEntry.Kind.MOVIE,"",oldId,true);vod.saveProgressVerified(config,db.vod().item("v",MediaEntry.Kind.MOVIE,"",oldId),40,100,false,123);
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"fid\":42,\"title\":\"Updated\",\"year\":2024,\"duration\":\"1:30:00\",\"agelimit\":16,\"fhd\":1,\"hdr\":true,\"request\":{\"cmd\":\"play\",\"fid\":42}}]}"));
            VodService.Slice slice=vod.openSearch("v",MediaEntry.Kind.MOVIE,"matrix").page(0,30);
            assertFalse(slice.more);assertEquals(1,slice.rows.size());StoredMedia found=slice.rows.get(0);
            assertEquals(oldId,found.entry.id);assertEquals("films",found.entry.categoryId);assertTrue(found.favorite);assertEquals(40,found.positionMs);
            assertEquals("2024",found.entry.metadata.get("year"));assertEquals("1:30:00",found.entry.metadata.get("duration"));assertEquals("16",found.entry.metadata.get("agelimit"));
            assertEquals("true",found.entry.metadata.get("hdr"));assertEquals(1,vod.list("v",MediaEntry.Kind.MOVIE,"",null,"",false,false,10,0).size());
            org.json.JSONObject request=new org.json.JSONObject(server.takeRequest().getBody().readUtf8());assertEquals("search",request.getString("cmd"));assertEquals("matrix",request.getString("query"));
        }
    }
    @Test public void nextLookupLoadsUncachedEpisodeAcrossSeasonBoundary()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-only]"+server.url("/api/v1/")).configuration("v","Library");
            new SourceService(db).registerLibrary(config);
            MediaEntry show=new MediaEntry(MediaEntry.Kind.SERIES,"show","Show","","","","","","",0,0,"{\"cmd\":\"show\",\"fid\":1}",Collections.emptyMap());
            db.vod().replaceCatalogue("v",MediaEntry.Kind.SERIES,Collections.emptyList(),Collections.singletonList(show));
            String first="{\"type\":\"multistream\",\"items\":[{\"type\":\"stream\",\"title\":\"S01E10\",\"fid\":110,\"request\":{\"cmd\":\"play\",\"fid\":110}},{\"type\":\"next\",\"request\":{\"offset\":1}}]}";
            server.enqueue(reply(first));StoredMedia current=vod.openEpisodes("v","show").page(0,1).rows.get(0);
            vod.saveProgressVerified(config,current,50,100,false,123);assertNull(vod.nextEpisode(current));
            server.enqueue(reply(first));server.enqueue(reply("{\"type\":\"multistream\",\"items\":[{\"type\":\"stream\",\"title\":\"S02E01\",\"fid\":201,\"request\":{\"cmd\":\"play\",\"fid\":201}}]}"));
            VodService.NextEpisodeLookup lookup=vod.openNextEpisodeLookup(config,current);VodService.NextEpisodeResult result=lookup.advance();
            assertTrue(result.complete);assertNotNull(result.next);assertEquals(2,result.next.entry.season);assertEquals(1,result.next.entry.episode);
            assertEquals(50,vod.item("v",MediaEntry.Kind.EPISODE,"show",current.entry.id).positionMs);
            assertEquals(3,server.getRequestCount());
            db.updateConfiguration(new SourceConfiguration(config.source,"", "changed-key","","AUTO","PAGED"));
            assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,lookup::advance).kind);assertEquals(3,server.getRequestCount());
        }
    }
    @Test public void failedNextLookupKeepsCurrentProgress()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-only]"+server.url("/api/v1/")).configuration("v","Library");
            new SourceService(db).registerLibrary(config);
            MediaEntry show=new MediaEntry(MediaEntry.Kind.SERIES,"show","Show","","","","","","",0,0,"{\"cmd\":\"show\"}",Collections.emptyMap());
            db.vod().replaceCatalogue("v",MediaEntry.Kind.SERIES,Collections.emptyList(),Collections.singletonList(show));
            MediaEntry e=new MediaEntry(MediaEntry.Kind.EPISODE,"episode","Episode","","","","","","show",1,1,"{\"request\":{\"cmd\":\"play\"}}",Collections.emptyMap());
            db.vod().replaceEpisodes("v","show",Collections.singletonList(e));StoredMedia current=vod.playable("v",MediaEntry.Kind.EPISODE,"show","episode");
            vod.saveProgressVerified(config,current,30,100,false,123);server.enqueue(new MockResponse().setResponseCode(503));
            assertEquals(SourceException.Kind.HTTP,assertThrows(SourceException.class,()->vod.openNextEpisodeLookup(config,current).advance()).kind);
            assertEquals(30,vod.item("v",MediaEntry.Kind.EPISODE,"show","episode").positionMs);
        }
    }
    @Test public void episodePagesPreserveProgressAndRejectChangedSeries()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-only]"+server.url("/api/v1/")).configuration("v","Library");
            new SourceService(db).registerLibrary(config);
            MediaEntry show=new MediaEntry(MediaEntry.Kind.SERIES,"show","Show","","","","","","",0,0,"{\"cmd\":\"show\",\"fid\":1}",Collections.emptyMap());
            db.vod().replaceCatalogue("v",MediaEntry.Kind.SERIES,Collections.emptyList(),Collections.singletonList(show));
            VodService.SectionSession session=vod.openEpisodes("v","show");
            server.enqueue(reply("{\"type\":\"multistream\",\"title\":\"Season 2\",\"items\":[{\"type\":\"stream\",\"title\":\"Episode 1\",\"fid\":101,\"request\":{\"cmd\":\"play\",\"fid\":101}},{\"type\":\"next\",\"request\":{\"offset\":1}}]}"));
            VodService.Slice first=session.page(0,1);assertTrue(first.more);StoredMedia episode=first.rows.get(0);assertEquals("show",episode.entry.seriesId);assertEquals(2,episode.entry.season);
            vod.saveProgressVerified(config,episode,40,100,false,123);
            server.enqueue(reply("{\"type\":\"multistream\",\"items\":[{\"type\":\"stream\",\"title\":\"Episode 2\",\"fid\":102,\"request\":{\"cmd\":\"play\",\"fid\":102}}]}"));
            VodService.Slice second=session.page(1,1);assertFalse(second.more);assertEquals(2,second.rows.get(0).entry.season);assertEquals(2,second.rows.get(0).entry.episode);
            assertEquals(40,vod.item("v",MediaEntry.Kind.EPISODE,"show",episode.entry.id).positionMs);
            MediaEntry changed=new MediaEntry(MediaEntry.Kind.SERIES,"show","Show","","","","","","",0,0,"{\"cmd\":\"show\",\"fid\":9}",Collections.emptyMap());
            db.vod().replaceCatalogue("v",MediaEntry.Kind.SERIES,Collections.emptyList(),Collections.singletonList(changed));
            assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->session.page(0,1)).kind);
            assertEquals(2,server.getRequestCount());
        }
    }
    @Test public void incrementalPageRemainsCachedWhenNextPageFails()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-only]"+server.url("/api/v1/")).configuration("v","Library");
            new SourceService(db).registerLibrary(config);
            String root="{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Films\",\"request\":{\"cmd\":\"flicks\",\"fid\":1}}]}";
            server.enqueue(reply(root));String section=vod.portalSections("v").get(0).id;
            server.enqueue(reply(root));VodService.SectionSession session=vod.openSection("v",MediaEntry.Kind.MOVIE,section);
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"One\",\"fid\":1,\"request\":{\"cmd\":\"play\",\"fid\":1}},{\"type\":\"next\",\"request\":{\"offset\":1}}]}"));
            VodService.Slice first=session.page(0,1);assertEquals(1,first.rows.size());assertTrue(first.more);StoredMedia movie=first.rows.get(0);
            vod.saveProgressVerified(config,movie,20,100,false,123);vod.setFavorite("v",MediaEntry.Kind.MOVIE,"",movie.entry.id,true);
            server.enqueue(new MockResponse().setResponseCode(503));assertThrows(SourceException.class,()->session.page(1,1));
            StoredMedia cached=vod.item("v",MediaEntry.Kind.MOVIE,"",movie.entry.id);assertEquals(20,cached.positionMs);assertTrue(cached.favorite);
            assertFalse(session.matches("v",MediaEntry.Kind.MOVIE,section));
        }
    }
    @Test public void oldPlaybackCannotWriteProgressAfterConnectionChanges()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=register(server,"a",IptvSource.Type.XTREAM);
            MediaEntry entry=new MediaEntry(MediaEntry.Kind.MOVIE,"film","Film","","","","mp4","https://example.test/film.mp4","",0,0);
            db.vod().replaceCatalogue("a",MediaEntry.Kind.MOVIE,Collections.emptyList(),Collections.singletonList(entry));
            StoredMedia movie=vod.playable("a",MediaEntry.Kind.MOVIE,"","film");
            vod.saveProgressVerified(config,movie,20,100,false,123);
            db.updateConfiguration(new SourceConfiguration(config.source,"new-user",config.password,"","AUTO","PAGED"));
            assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->vod.saveProgressVerified(config,movie,80,100,false,124)).kind);
            assertEquals(20,db.vod().item("a",MediaEntry.Kind.MOVIE,"","film").positionMs);
        }
    }
    @Test public void portalCacheAndDescendantCategoriesSurviveFailedRefresh()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-only]"+server.url("/api/v1/")).configuration("v","Library");
            new SourceService(db).registerLibrary(config);
            server.enqueue(reply("{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Parent\",\"request\":{\"cmd\":\"parent\"}}]}"));
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"category\",\"title\":\"Child\",\"request\":{\"cmd\":\"child\"}}]}"));
            server.enqueue(reply("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"title\":\"Film\",\"request\":{\"cmd\":\"play\",\"id\":1}}]}"));
            assertEquals(1,vod.refreshLibrary("v"));
            String parent=vod.categories("v",MediaEntry.Kind.MOVIE).get(0).id;
            StoredMedia movie=vod.list("v",MediaEntry.Kind.MOVIE,"",parent,"",false,false,10,0).get(0);
            vod.saveProgress("v",MediaEntry.Kind.MOVIE,"",movie.entry.id,10,100,false,123);
            server.enqueue(new MockResponse().setResponseCode(503));
            assertThrows(SourceException.class,()->vod.refreshLibrary("v"));
            assertEquals(10,vod.item("v",MediaEntry.Kind.MOVIE,"",movie.entry.id).positionMs);
            assertEquals(2,vod.categories("v",MediaEntry.Kind.MOVIE).size());
        }
    }
    @Test public void m3uMovieHeadersSurviveStorageAndResolve()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();register(server,"m",IptvSource.Type.M3U);
            server.enqueue(reply("#EXTM3U\n#EXTINF:-1 media-type=\"movie\" group-title=\"Films\",Film\n#EXTVLCOPT:http-user-agent=MovieAgent\nhttps://example.test/film.m3u8\n#EXTINF:-1,News\nhttps://example.test/live.m3u8\n"));
            assertEquals(1,vod.refresh("m",MediaEntry.Kind.MOVIE));
            StoredMedia movie=vod.list("m",MediaEntry.Kind.MOVIE,"",null,"",false,false,10,0).get(0);
            assertEquals("MovieAgent",movie.entry.headers.get("User-Agent"));
            assertEquals("MovieAgent",vod.resolve("m",MediaEntry.Kind.MOVIE,"",movie.entry.id).headers.get("User-Agent"));
            assertEquals("Films",vod.categories("m",MediaEntry.Kind.MOVIE).get(0).name);
        }
    }
    @Test public void movieRefreshLoadsCategoriesAndKeepsCachedDataOnFailure()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();register(server,"a",IptvSource.Type.XTREAM);
            server.enqueue(reply("[{\"category_id\":\"1\",\"category_name\":\"Drama\"}]"));
            server.enqueue(reply("[{\"stream_id\":7,\"name\":\"Film\",\"category_id\":\"1\",\"container_extension\":\"mp4\"}]"));
            assertEquals(1,vod.refresh("a",MediaEntry.Kind.MOVIE));
            assertEquals("Drama",vod.categories("a",MediaEntry.Kind.MOVIE).get(0).name);
            assertTrue(vod.playable("a",MediaEntry.Kind.MOVIE,"","7").entry.url.endsWith("/movie/demo/synthetic/7.mp4"));
            vod.setFavorite("a",MediaEntry.Kind.MOVIE,"","7",true);
            vod.saveProgress("a",MediaEntry.Kind.MOVIE,"","7",50,100,false,123);
            server.enqueue(reply("[]"));server.enqueue(reply("[]"));
            assertEquals(SourceException.Kind.EMPTY_PLAYLIST,assertThrows(SourceException.class,()->vod.refresh("a",MediaEntry.Kind.MOVIE)).kind);
            StoredMedia movie=vod.list("a",MediaEntry.Kind.MOVIE,"",null,null,true,true,10,0).get(0);
            assertEquals(50,movie.positionMs);assertTrue(movie.favorite);
            assertEquals("Drama",vod.categories("a",MediaEntry.Kind.MOVIE).get(0).name);
        }
    }
    @Test public void seriesAndEpisodesLoadSeparately()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();register(server,"a",IptvSource.Type.XTREAM);
            server.enqueue(reply("[]"));
            server.enqueue(reply("[{\"series_id\":1,\"name\":\"Show\"}]"));
            assertEquals(1,vod.refresh("a",MediaEntry.Kind.SERIES));
            server.enqueue(reply("{\"episodes\":{\"2\":[{\"id\":9,\"title\":\"Episode\",\"episode_num\":1}]}}"));
            assertEquals(1,vod.refreshEpisodes("a","1"));
            StoredMedia item=vod.playable("a",MediaEntry.Kind.EPISODE,"1","9");
            assertEquals(2,item.entry.season);assertTrue(item.entry.url.endsWith("/series/demo/synthetic/9.mp4"));
            assertThrows(SourceException.class,()->vod.playable("a",MediaEntry.Kind.SERIES,"","1"));
            assertThrows(SourceException.class,()->vod.refreshEpisodes("a","missing"));
            assertEquals(3,server.getRequestCount());
        }
    }
    @Test public void disabledSourcesAreExcluded()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();register(server,"a",IptvSource.Type.XTREAM);register(server,"b",IptvSource.Type.M3U);
            assertEquals(2,vod.sources().size());db.setSourceEnabled("a",false);db.setSourceEnabled("b",false);
            assertTrue(vod.sources().isEmpty());
            assertThrows(SourceException.class,()->vod.refresh("a",MediaEntry.Kind.MOVIE));
            assertThrows(SourceException.class,()->vod.refresh("b",MediaEntry.Kind.MOVIE));
            assertEquals(0,server.getRequestCount());
        }
    }
    @Test public void staleConnectionCannotCommitVodCatalogue()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();SourceConfiguration old=register(server,"a",IptvSource.Type.XTREAM);
            db.updateConfiguration(new SourceConfiguration(old.source,"changed","synthetic","","AUTO","PAGED"));
            MediaEntry movie=new MediaEntry(MediaEntry.Kind.MOVIE,"1","Movie","","","","mp4","https://example.test/1.mp4","",0,0);
            assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->db.vod().replaceVerified(old,MediaEntry.Kind.MOVIE,"",Collections.emptyList(),Collections.singletonList(movie))).kind);
            assertNull(db.vod().item("a",MediaEntry.Kind.MOVIE,"","1"));
        }
    }
    @Test public void resolvedAgeUsesFreshEpisodeAndParentMetadata()throws Exception{try(MockWebServer server=new MockWebServer()){server.start();register(server,"a",IptvSource.Type.XTREAM);MediaEntry show=new MediaEntry(MediaEntry.Kind.SERIES,"s","Show","","","","","","",0,0,"",Collections.emptyMap(),Collections.singletonMap("agelimit","6"));db.vod().replaceCatalogue("a",MediaEntry.Kind.SERIES,Collections.emptyList(),Collections.singletonList(show));MediaEntry ep=new MediaEntry(MediaEntry.Kind.EPISODE,"e","Episode","","","","mp4","https://example.test/e.mp4","s",1,1,"",Collections.emptyMap(),Collections.singletonMap("agelimit","6"));db.vod().replaceEpisodes("a","s",Collections.singletonList(ep));StoredMedia stored=vod.playable("a",MediaEntry.Kind.EPISODE,"s","e");assertEquals(6,vod.parentalTarget(stored).minimumAge);MediaEntry changed=new MediaEntry(show.kind,show.id,show.name,"","","","","","",0,0,"",Collections.emptyMap(),Collections.singletonMap("agelimit","18"));db.vod().replaceCatalogue("a",MediaEntry.Kind.SERIES,Collections.emptyList(),Collections.singletonList(changed));assertEquals("18",vod.resolve("a",MediaEntry.Kind.EPISODE,"s","e").attributes.get("lunatv_vod_age"));}}
}
