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
public class SourceServiceTest {
    private static final String NAME="source-service-test.db";
    private Context context;private ChannelDb db;private SourceService service;
    @Before public void setup(){context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());service=new SourceService(db);}
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private static MockResponse reply(String text){return new MockResponse().setBody(text);}
    private static SourceConfiguration config(MockWebServer s,String id,IptvSource.Type type){
        return new SourceConfiguration(new IptvSource(id,type,id,s.url("/").toString(),Collections.emptyMap()),"demo","synthetic","02:00:00:00:00:01","AUTO","PAGED");
    }
    @Test public void libraryRegistrationNeedsNoChannelsAndKeepsCredentialsEncrypted()throws Exception{
        SourceConfiguration config=VPortalLink.parse("portal::[key:synthetic-library-key]https://example.test/api/v1/").configuration("library","Library");
        service.registerLibrary(config);
        assertTrue(service.channels().isEmpty());assertEquals(1,service.sources().size());
        assertEquals("synthetic-library-key",service.configuration("library").password);
        try(android.database.Cursor row=db.getReadableDatabase().rawQuery("SELECT protected_config FROM sources WHERE id='library'",null)){
            assertTrue(row.moveToFirst());assertFalse(new String(row.getBlob(0),java.nio.charset.StandardCharsets.ISO_8859_1).contains("synthetic-library-key"));
        }
        StoredSource expected=service.source("library");
        SourceConfiguration next=VPortalLink.parse("portal::[key:changed-key]https://example.test/api/v1/").configuration("library","Renamed");
        service.editLibrary(expected,config,next);
        assertEquals("Renamed",service.source("library").name);assertEquals("changed-key",service.configuration("library").password);
        assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->service.editLibrary(expected,config,next)).kind);
        service.delete("library");assertTrue(service.sources().isEmpty());
    }
    @Test public void failedInstallAndRefreshPreserveRegistry()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.enqueue(new MockResponse().setResponseCode(401));
            s.enqueue(reply("#EXTM3U\\n#EXTINF:-1 channel-id=1,Old\\nhttp://example.test/one.ts\\n".replace("\\n","\n")));
            s.enqueue(new MockResponse().setResponseCode(503));s.start();
            SourceConfiguration c=config(s,"a",IptvSource.Type.M3U);
            assertThrows(SourceException.class,()->service.add(c));assertTrue(service.sources().isEmpty());
            service.add(c);assertEquals("Old",service.channels().get(0).channel.name);
            assertThrows(SourceException.class,()->service.refresh("a"));assertEquals("Old",service.channels().get(0).channel.name);
        }
    }
    @Test public void staleConfigurationCannotReplaceCatalogue()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();SourceConfiguration old=config(s,"a",IptvSource.Type.M3U);db.register(old);
            SourceConfiguration changed=new SourceConfiguration(old.source,"changed","synthetic","","AUTO","PAGED");
            db.updateConfiguration(changed);
            Playlist p=new Playlist(Collections.singletonList(new Channel("A","http://example.test/1","G","1","")),Collections.emptyList(),Collections.emptyMap());
            assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->db.replaceIfCurrent(old,p)).kind);
            assertTrue(service.channels().isEmpty());
        }
    }
    @Test public void stalkerResolvesEveryAttemptWithoutStoringTemporaryUrl()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.enqueue(reply("{\"js\":{\"token\":\"test\"}}"));s.enqueue(reply("{\"js\":{\"id\":1}}"));
            s.enqueue(reply("{\"js\":[{\"id\":\"2\",\"title\":\"News\"}]}"));
            s.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":1,\"name\":\"One\",\"cmd\":\"ffmpeg http://localhost/ch/1\",\"tv_genre_id\":\"2\"}]}}"));
            s.enqueue(reply("{\"js\":[{\"id\":\"films\",\"title\":\"Films\"}]}"));
            s.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"film\",\"name\":\"Film\",\"cmd\":\"ffmpeg /film\"}]}}"));
            s.enqueue(reply("{\"js\":[{\"id\":\"shows\",\"title\":\"Shows\"}]}"));
            s.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"show\",\"name\":\"Show\"}]}}"));
            s.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/one.ts?t=1\"}}"));
            s.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/one.ts?t=2\"}}"));s.start();
            SourceConfiguration c=config(s,"portal",IptvSource.Type.STALKER);assertFalse(service.add(c));
            assertNotNull(db.vod().item("portal",MediaEntry.Kind.MOVIE,"","film"));
            assertNotNull(db.vod().item("portal",MediaEntry.Kind.SERIES,"","show"));
            StoredChannel row=service.channels().get(0);assertEquals(IptvSource.Type.STALKER,row.sourceType);
            assertEquals("",row.channel.url);
            assertTrue(service.resolvePlayback(row.sourceId,row.key).stream.url.endsWith("t=1"));
            assertTrue(service.resolvePlayback(row.sourceId,row.key).stream.url.endsWith("t=2"));
            assertEquals("",service.channels().get(0).channel.url);
            db.setSourceEnabled(row.sourceId,false);assertThrows(SourceException.class,()->service.resolve(row.sourceId,row.key));
            assertEquals(10,s.getRequestCount());
        }
    }
    @Test public void initialStalkerLiveFailureStillSavesVerifiedMoviesAndSeries()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("{\"js\":{\"token\":\"test\"}}"));server.enqueue(reply("{\"js\":{\"id\":1}}"));
            server.enqueue(reply("{\"js\":[]}"));server.enqueue(reply("{\"js\":{}}"));server.enqueue(reply("{\"js\":{}}"));
            server.enqueue(reply("{\"js\":[{\"id\":\"films\",\"title\":\"Films\"}]}"));server.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"film\",\"name\":\"Film\",\"cmd\":\"ffmpeg /film\"}]}}"));
            server.enqueue(reply("{\"js\":[{\"id\":\"shows\",\"title\":\"Shows\"}]}"));server.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"show\",\"name\":\"Show\"}]}}"));server.start();
            assertTrue(service.add(config(server,"portal",IptvSource.Type.STALKER)));assertEquals(1,service.sources().size());assertTrue(service.channels().isEmpty());assertNotNull(db.vod().item("portal",MediaEntry.Kind.MOVIE,"","film"));assertNotNull(db.vod().item("portal",MediaEntry.Kind.SERIES,"","show"));assertEquals(9,server.getRequestCount());
        }
    }
    @Test public void verifiedStalkerPrefixesAreSavedAndPartialRefreshDoesNotDeleteOldRows()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();server.enqueue(reply("{\"js\":{\"token\":\"test\"}}"));server.enqueue(reply("{\"js\":{\"id\":1}}"));
            for(int pass=1;pass<=2;pass++){
                server.enqueue(reply("{\"js\":[]}"));
                server.enqueue(reply("{\"js\":{\"total_items\":2,\"data\":[{\"id\":\""+pass+"\",\"name\":\"Channel "+pass+"\",\"cmd\":\"ffmpeg /channel\"}]}}"));server.enqueue(new MockResponse().setResponseCode(503));
                server.enqueue(reply("{\"js\":[]}"));server.enqueue(reply("{\"js\":{\"total_items\":2,\"data\":[{\"id\":\"film"+pass+"\",\"name\":\"Film "+pass+"\",\"cmd\":\"ffmpeg /film\"}]}}"));server.enqueue(new MockResponse().setResponseCode(503));
                server.enqueue(reply("{\"js\":[]}"));server.enqueue(reply("{\"js\":{\"total_items\":2,\"data\":[{\"id\":\"show"+pass+"\",\"name\":\"Show "+pass+"\"}]}}"));server.enqueue(new MockResponse().setResponseCode(503));
            }
            assertTrue(service.add(config(server,"portal",IptvSource.Type.STALKER)));assertEquals(1,service.sources().size());assertEquals(1,service.channels().size());
            assertNotNull(db.vod().item("portal",MediaEntry.Kind.MOVIE,"","film1"));assertNotNull(db.vod().item("portal",MediaEntry.Kind.SERIES,"","show1"));
            assertTrue(service.refresh("portal"));assertEquals(2,service.channels().size());
            for(int pass=1;pass<=2;pass++){assertNotNull(db.vod().item("portal",MediaEntry.Kind.MOVIE,"","film"+pass));assertNotNull(db.vod().item("portal",MediaEntry.Kind.SERIES,"","show"+pass));}
            assertEquals(20,server.getRequestCount());
        }
    }
    @Test public void initialStalkerAllFailedDoesNotRegisterEmptySource()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(reply("{\"js\":{\"token\":\"test\"}}"));server.enqueue(reply("{\"js\":{\"id\":1}}"));server.enqueue(reply("{\"js\":[]}"));server.enqueue(reply("{\"js\":{}}"));server.enqueue(reply("{\"js\":{}}"));server.enqueue(new MockResponse().setResponseCode(503));server.enqueue(new MockResponse().setResponseCode(503));server.start();
            assertThrows(SourceException.class,()->service.add(config(server,"portal",IptvSource.Type.STALKER)));assertTrue(service.sources().isEmpty());assertEquals(7,server.getRequestCount());
        }
    }
    @Test public void verifiedEditIsAtomicAndPreservesSourceIdentity()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.enqueue(reply("#EXTM3U\n#EXTINF:-1 tvg-id=\"one\",Old\nhttp://example.test/one.ts\n"));
            s.enqueue(new MockResponse().setResponseCode(401));
            s.enqueue(reply("#EXTM3U\n#EXTINF:-1 tvg-id=\"one\",New\nhttp://example.test/two.ts\n"));s.start();
            SourceConfiguration old=config(s,"a",IptvSource.Type.M3U);service.add(old);
            String key=service.channels().get(0).key;
            SourceConfiguration next=SourceConfiguration.defaults(new IptvSource("a",IptvSource.Type.M3U,"Renamed",s.url("/new").toString(),Collections.emptyMap()));
            StoredSource before=service.source("a");
            assertThrows(SourceException.class,()->service.edit(before,old,next));
            assertEquals(old.source.endpoint,service.configuration("a").source.endpoint);
            assertEquals("Old",service.channels().get(0).channel.name);
            service.edit(before,old,next);
            assertEquals(next.source.endpoint,service.configuration("a").source.endpoint);
            assertEquals("Renamed",service.source("a").name);assertEquals("New",service.channels().get(0).channel.name);
            assertEquals(key,service.channels().get(0).key);
        }
    }
    @Test public void staleEditCannotOverwriteRenamedSource()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.start();SourceConfiguration old=config(s,"a",IptvSource.Type.M3U);db.register(old);
            StoredSource before=service.source("a");service.rename("a","New name");
            Playlist p=new Playlist(Collections.singletonList(new Channel("A","http://example.test/1","G","1","")),Collections.emptyList(),Collections.emptyMap());
            assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->db.editVerified(before,old,old,p)).kind);
            assertEquals("New name",service.source("a").name);assertTrue(service.channels().isEmpty());
        }
    }
    @Test public void manageSourceWithoutNetwork(){
        IptvSource src=new IptvSource("a",IptvSource.Type.M3U,"Old","https://example.test",Collections.emptyMap());
        db.install(SourceConfiguration.defaults(src),new Playlist(Collections.singletonList(new Channel("A","https://example.test/live","G","1","")),Collections.emptyList(),Collections.emptyMap()));
        service.rename("a","New");assertEquals("New",service.source("a").name);
        service.setEnabled("a",false);assertTrue(service.channels().isEmpty());
        service.setEnabled("a",true);assertEquals(1,service.channels().size());
        service.delete("a");assertTrue(service.sources().isEmpty());assertTrue(service.channels().isEmpty());
    }

    @Test public void favoriteFlagPreservesOtherPreferencesAndCatalogueRefresh(){
        IptvSource src=new IptvSource("a",IptvSource.Type.M3U,"A","https://example.test",Collections.emptyMap());
        Playlist p=new Playlist(Collections.singletonList(new Channel("A","https://example.test/live","G","1","")),Collections.emptyList(),Collections.emptyMap());
        db.install(SourceConfiguration.defaults(src),p);
        String key=service.channels().get(0).key;
        db.setPreferences("a",key,new ChannelPreferences(false,false,"Custom","My group",7));
        service.setFavorite("a",key,true);
        db.replace(src,p);
        StoredChannel row=service.channels().get(0);assertTrue(row.preferences.favorite);
        assertEquals("Custom",row.preferences.customName);assertEquals("My group",row.preferences.customGroup);assertEquals(Integer.valueOf(7),row.preferences.sortOrder);
        service.setFavorite("a",key,false);assertFalse(service.channels().get(0).preferences.favorite);
        service.setEnabled("a",false);assertThrows(IllegalArgumentException.class,()->service.setFavorite("a",key,true));
    }

    @Test public void channelEditsSurviveRefreshWithoutOverwritingFavorites(){
        IptvSource src=new IptvSource("a",IptvSource.Type.M3U,"A","https://example.test",Collections.emptyMap());
        Playlist p=new Playlist(Collections.singletonList(new Channel("Original","https://example.test/live","News","1","")),Collections.emptyList(),Collections.emptyMap());
        db.install(SourceConfiguration.defaults(src),p);
        String key=service.channels().get(0).key;service.setFavorite("a",key,true);
        service.renameChannel("a",key,"Custom");service.groupChannel("a",key,"My group");service.hideChannel("a",key,true);
        db.replace(src,p);assertTrue(service.channels().isEmpty());
        StoredChannel hidden=service.editableChannels("a").get(0);
        assertEquals("Custom",hidden.displayChannel().name);assertEquals("My group",hidden.displayChannel().group);
        assertTrue(hidden.preferences.favorite);assertTrue(hidden.preferences.hidden);
        service.hideChannel("a",key,false);service.renameChannel("a",key,null);service.groupChannel("a",key,null);
        StoredChannel restored=service.channels().get(0);assertEquals("Original",restored.displayChannel().name);assertEquals("News",restored.displayChannel().group);assertTrue(restored.preferences.favorite);
    }
    @Test public void customOrderPersistsAcrossRefreshAndCanReset(){
        IptvSource src=new IptvSource("a",IptvSource.Type.M3U,"A","https://example.test",Collections.emptyMap());
        Playlist p=new Playlist(java.util.Arrays.asList(new Channel("A","https://example.test/a","G","1",""),new Channel("B","https://example.test/b","G","2",""),new Channel("C","https://example.test/c","G","3","")),Collections.emptyList(),Collections.emptyMap());
        db.install(SourceConfiguration.defaults(src),p);String key=service.channels().get(2).key;
        service.moveChannel("a",key,-1);service.moveChannel("a",key,-1);service.moveChannel("a",key,-1);
        assertEquals("C",service.channels().get(0).channel.name);db.replace(src,p);
        assertEquals("C",service.channels().get(0).channel.name);
        service.resetChannelOrder("a");assertEquals("A",service.channels().get(0).channel.name);
        assertNull(service.channels().get(0).preferences.sortOrder);
        assertThrows(IllegalArgumentException.class,()->service.moveChannel("a",key,2));
    }
    @Test public void channelEditsAreScopedAndRejectMissingKeys(){
        IptvSource a=new IptvSource("a",IptvSource.Type.M3U,"A","https://example.test/a",Collections.emptyMap());
        IptvSource b=new IptvSource("b",IptvSource.Type.M3U,"B","https://example.test/b",Collections.emptyMap());
        Playlist p=new Playlist(Collections.singletonList(new Channel("Original","https://example.test/live","News","1","")),Collections.emptyList(),Collections.emptyMap());
        db.install(SourceConfiguration.defaults(a),p);db.install(SourceConfiguration.defaults(b),p);
        String key=service.editableChannels("a").get(0).key;
        service.groupChannel("a",key,"");assertEquals("",service.editableChannels("a").get(0).displayChannel().group);
        assertEquals("News",service.editableChannels("b").get(0).displayChannel().group);
        assertThrows(IllegalArgumentException.class,()->service.renameChannel("a","missing","X"));
        assertThrows(IllegalArgumentException.class,()->service.renameChannel("a",key,"  "));
    }


    @Test public void metadataPlaybackAndLogoResolveFreshProtectedRecord()throws Exception{
        SourceConfiguration config=SourceConfiguration.defaults(new IptvSource("a",IptvSource.Type.M3U,"Source","https://invalid.example/list",Collections.emptyMap()));
        Channel first=new Channel("One","https://invalid.example/old.ts","G","epg","https://invalid.example/old.png","stable","1","append","/old/{utc}",7,Collections.singletonMap("User-Agent","Old"),Collections.emptyMap());
        db.install(config,new Playlist(Collections.singletonList(first),Collections.emptyList(),Collections.emptyMap()));
        StoredChannel metadata=service.navigationChannels().get(0);String oldLogo=metadata.channel.logo;
        assertEquals(first.logo,service.channelLogo(oldLogo));
        Channel next=new Channel("Renamed","https://invalid.example/new.ts","G","epg","https://invalid.example/new.png","stable","1","append","/new/{utc}",7,Collections.singletonMap("User-Agent","New"),Collections.emptyMap());
        db.replace(config.source,new Playlist(Collections.singletonList(next),Collections.emptyList(),Collections.emptyMap()));
        SourceService.PlaybackBinding binding=service.resolvePlayback("a",metadata.key);assertTrue(binding.row.protectedLoaded);assertEquals(next.url,binding.stream.url);assertEquals(next.headers,binding.stream.headers);assertEquals(next.catchupSource,binding.row.channel.catchupSource);assertNull(service.channelLogo(oldLogo));String newLogo=service.navigationChannels().get(0).channel.logo;assertEquals(next.logo,service.channelLogo(newLogo));
        db.hideChannel("a",metadata.key,true);assertNull(service.channelLogo(newLogo));assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->service.resolvePlayback("a",metadata.key)).kind);
        db.hideChannel("a",metadata.key,false);db.setSourceEnabled("a",false);assertNull(service.channelLogo(newLogo));assertThrows(SourceException.class,()->service.resolvePlayback("a",metadata.key));
    }

    @Test public void stalkerRefreshAttemptsIndependentCataloguesAndKeepsFailedCaches()throws Exception{
        try(MockWebServer s=new MockWebServer()){
            s.enqueue(reply("{\"js\":{\"token\":\"test\"}}"));s.enqueue(reply("{\"js\":{\"id\":1}}"));
            s.enqueue(reply("{\"js\":[{\"id\":\"2\",\"title\":\"News\"}]}"));
            s.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":1,\"name\":\"One\",\"cmd\":\"ffmpeg /ch/1\",\"tv_genre_id\":\"2\"}]}}"));
            s.enqueue(reply("{\"js\":[{\"id\":\"films\",\"title\":\"Films\"}]}"));
            s.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"film\",\"name\":\"Old film\",\"cmd\":\"ffmpeg /film\"}]}}"));
            s.enqueue(reply("{\"js\":[{\"id\":\"shows\",\"title\":\"Shows\"}]}"));
            s.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"show\",\"name\":\"Old show\"}]}}"));
            s.start();assertFalse(service.add(config(s,"portal",IptvSource.Type.STALKER)));
            s.enqueue(new MockResponse().setResponseCode(503));
            s.enqueue(reply("{\"js\":[{\"id\":\"films\",\"title\":\"Films\"}]}"));
            s.enqueue(new MockResponse().setResponseCode(503));
            s.enqueue(reply("{\"js\":[{\"id\":\"shows\",\"title\":\"Shows\"}]}"));
            s.enqueue(reply("{\"js\":{\"total_items\":1,\"data\":[{\"id\":\"show\",\"name\":\"New show\"}]}}"));
            assertTrue(service.refresh("portal"));
            assertEquals("One",service.channels().get(0).channel.name);
            assertEquals("Old film",db.vod().item("portal",MediaEntry.Kind.MOVIE,"","film").entry.name);
            assertEquals("New show",db.vod().item("portal",MediaEntry.Kind.SERIES,"","show").entry.name);
            assertEquals(13,s.getRequestCount());
            db.close();db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());
            assertNotNull(db.vod().item("portal",MediaEntry.Kind.MOVIE,"","film"));
            assertEquals("New show",db.vod().item("portal",MediaEntry.Kind.SERIES,"","show").entry.name);
        }
    }
}
