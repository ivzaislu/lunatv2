package app.lunatv.player.data;

import android.content.Context;
import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.EpgMatch;
import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class EpgCoordinatorTest {
    private static final String NAME="epg-coordinator-test.db";
    private static final long NOW=XmltvParser.dateMillis("20261204083000 +0000");
    private static final long HOUR=3600000L;
    private Context context;private ChannelDb db;private EpgStore store;private SecretCipher cipher;
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);
        cipher=SecretCipherTest.testCipher();db=new ChannelDb(context,NAME,cipher);store=db.epg();
    }
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private IptvSource source(String id,String... urls){
        IptvSource s=new IptvSource(id,IptvSource.Type.M3U,id,"https://example.test/"+id,Collections.emptyMap());
        db.register(s);catalogue(s,urls);return s;
    }
    private void catalogue(IptvSource source,String... urls){
        Channel channel=new Channel("News","https://example.test/live","News","same-id","");
        db.replace(source,new Playlist(Collections.singletonList(channel),Arrays.asList(urls),Collections.emptyMap()));
    }
    private String key(String source){return db.channels(source,true,false).get(0).key;}
    private EpgSource owned(String source){
        for(EpgSource feed:store.sources())if(source.equals(feed.ownerSource))return feed;
        throw new AssertionError("Owned feed missing");
    }
    private static String xml(String title){
        return "<tv><channel id='same-id'><display-name>News</display-name></channel><programme channel='same-id' start='20261204080000 +0000' stop='20261204090000 +0000'><title>"+title+"</title></programme></tv>";
    }
    private void load(String feed,String title)throws Exception{
        store.replace(feed,new ByteArrayInputStream(xml(title).getBytes(StandardCharsets.UTF_8)),NOW-HOUR,NOW+HOUR,NOW);
    }
    @Test public void ownedFeedsCannotMixWithOtherPlaylistIds()throws Exception{
        source("a","https://example.test/a.xml");source("b","https://example.test/b.xml");
        source("c");store.register(new EpgSource("global","Global","https://example.test/global",true,0,0,0));
        store.reconcileDiscovered();load(owned("a").id,"A");load(owned("b").id,"B");load("global","Global");
        assertEquals("A",store.current(store.match("a",key("a")),NOW).title);
        assertEquals("B",store.current(store.match("b",key("b")),NOW).title);
        assertEquals("Global",store.current(store.match("c",key("c")),NOW).title);
        db.setSourceEnabled("a",false);assertNull(store.match("a",key("a")));
        assertEquals(2,store.activeSources().size());
    }
    @Test public void reconciliationPreservesUnchangedSettingsAndRemovesObsoleteFeeds()throws Exception{
        IptvSource source=source("a","https://example.test/guide","https://example.test/guide");
        store.reconcileDiscovered();EpgSource old=owned("a");assertEquals(1,store.sources().size());
        store.configure(old.id,"Custom",false,42,30);load(old.id,"Old");
        store.reconcileDiscovered();EpgSource same=owned("a");
        assertEquals(old.id,same.id);assertEquals("Custom",same.name);assertFalse(same.enabled);
        assertEquals(42,same.priority);assertEquals(30,same.shiftMinutes);assertEquals(NOW,same.updatedAt);
        catalogue(source,"https://example.test/new-guide");store.reconcileDiscovered();
        assertEquals(1,store.sources().size());assertNotEquals(old.id,owned("a").id);
        db.deleteSource("a");assertTrue(store.sources().isEmpty());
    }
    @Test public void disabledOwnerRejectsImportAlreadyDownloaded()throws Exception{
        source("a","https://example.test/guide");store.reconcileDiscovered();EpgSource feed=owned("a");
        load(feed.id,"Old");db.setSourceEnabled("a",false);
        SourceException ex=assertThrows(SourceException.class,()->store.replaceIfActive(feed,
            new ByteArrayInputStream(xml("New").getBytes(StandardCharsets.UTF_8)),NOW-HOUR,NOW+HOUR,NOW+1));
        assertEquals(SourceException.Kind.CANCELLED,ex.kind);
        db.setSourceEnabled("a",true);assertEquals("Old",store.current(store.match("a",key("a")),NOW).title);
    }
    @Test public void automaticPolicyAndManualRefreshUseDiscoveredFeeds()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody(xml("First")));server.enqueue(new MockResponse().setBody(xml("Second")));server.start();
            source("a",server.url("/guide.xml").toString());
            File cache=new File(context.getCacheDir(),"coordinator-test");
            EpgCoordinator coordinator=new EpgCoordinator(store,cache);
            assertTrue(coordinator.update(false,NOW,0,7,7).isEmpty());assertEquals(0,server.getRequestCount());
            List<EpgSync.Result> first=coordinator.update(false,NOW,12,7,7);
            assertEquals(1,first.size());assertNull(first.get(0).failure);
            assertEquals("First",coordinator.current("a",key("a"),NOW).title);
            assertTrue(coordinator.update(false,NOW+1,12,7,7).isEmpty());
            assertEquals(1,coordinator.update(true,NOW+2,0,7,7).size());
            assertEquals("Second",coordinator.current("a",key("a"),NOW).title);assertEquals(2,server.getRequestCount());
            assertEquals(0,cache.list().length);cache.delete();
        }
    }
    @Test public void migrationFromV6PreservesIndependentGuide()throws Exception{
        source("a");
        SQLiteDatabase old=db.getWritableDatabase();
        old.execSQL("DROP TABLE epg_bindings");old.execSQL("DROP TABLE epg_names");
        old.execSQL("DROP TABLE epg_programmes");old.execSQL("DROP TABLE epg_channels");old.execSQL("DROP TABLE epg_sources");
        EpgStore.create(old);
        ContentValues row=new ContentValues();row.put("id","old");row.put("name","Existing");
        row.put("endpoint",cipher.seal(SecretCipher.scope("epg:endpoint","old",""),"https://example.test/old.xml"));
        row.put("enabled",1);row.put("priority",10);row.put("shift_minutes",15);old.insertOrThrow("epg_sources",null,row);
        old.setVersion(6);db.close();db=new ChannelDb(context,NAME,cipher);store=db.epg();
        assertEquals("Existing",store.sources().get(0).name);assertNull(store.sources().get(0).ownerSource);
        assertEquals("https://example.test/old.xml",store.sources().get(0).endpoint);
        store.reconcileDiscovered();assertEquals(1,store.sources().size());
    }
    @Test public void staleDiscoveredDownloadCannotCommitBeforeReconciliation()throws Exception{
        IptvSource source=source("a","https://example.test/old-guide");store.reconcileDiscovered();
        EpgSource old=owned("a");load(old.id,"Old");
        catalogue(source,"https://example.test/new-guide");
        SourceException failure=assertThrows(SourceException.class,()->store.replaceIfActive(old,
            new ByteArrayInputStream(xml("Stale").getBytes(StandardCharsets.UTF_8)),NOW-HOUR,NOW+HOUR,NOW+1));
        assertEquals(SourceException.Kind.CANCELLED,failure.kind);
        assertEquals("Old",store.current(new EpgMatch(old.id,"same-id",0,false),NOW).title);
        store.reconcileDiscovered();assertNotEquals(old.id,owned("a").id);
        assertThrows(SourceException.class,()->store.replaceIfActive(old,
            new ByteArrayInputStream(xml("Deleted").getBytes(StandardCharsets.UTF_8)),NOW-HOUR,NOW+HOUR,NOW+1));
    }
    @Test public void disabledAutoStillCleansAbandonedCache(){
        File cache=new File(context.getCacheDir(),"cleanup-test");assertTrue(cache.isDirectory()||cache.mkdirs());
        File stale=new File(cache,"epg-old.download");File unrelated=new File(cache,"other.txt");
        try{
            assertTrue(stale.createNewFile());assertTrue(unrelated.createNewFile());
            new EpgCoordinator(store,cache).update(false,NOW,0,7,7);
            assertFalse(stale.exists());assertTrue(unrelated.exists());
        }catch(java.io.IOException ex){throw new AssertionError(ex);}
        finally{stale.delete();unrelated.delete();cache.delete();}
    }
    @Test public void settingsDefaultsAndPersistence(){
        android.content.SharedPreferences prefs=context.getSharedPreferences("epg-coordinator-test",Context.MODE_PRIVATE);
        prefs.edit().clear().commit();EpgSettings first=new EpgSettings(prefs);
        assertEquals(12,first.intervalHours());assertEquals(7,first.pastDays());assertEquals(7,first.futureDays());
        first.setIntervalHours(0);first.setPastDays(30);first.setFutureDays(14);
        EpgSettings second=new EpgSettings(prefs);assertEquals(0,second.intervalHours());
        assertEquals(30,second.pastDays());assertEquals(14,second.futureDays());
        assertThrows(IllegalArgumentException.class,()->second.setFutureDays(0));
        prefs.edit().clear().commit();
    }
    @Test public void metadataAndLiteralChannelSearchDoNotExposeEndpoints()throws Exception{
        source("a","https://example.test/guide?password=synthetic");store.reconcileDiscovered();
        EpgSource feed=owned("a");
        String xml="<tv><channel id='same-id'><display-name>News 100%</display-name></channel><channel id='other'><display-name>News 100X</display-name></channel><programme channel='same-id' start='20261204080000 +0000' stop='20261204090000 +0000'><title>Title</title></programme></tv>";
        store.replace(feed.id,new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),NOW-HOUR,NOW+HOUR,NOW);
        app.lunatv.player.model.EpgFeedInfo info=store.feedInfo().get(0);
        assertEquals("a",info.ownerSource);assertTrue(info.active());
        assertEquals("same-id",store.searchChannels(feed.id,"NEWS 100%",10,0).get(0).id);
        assertEquals(1,store.searchChannels(feed.id,"100%",10,0).size());
        assertEquals(1,store.searchChannels(feed.id,"SAME-ID",10,0).size());
        assertEquals(1,store.searchChannels(feed.id,"",1,1).size());
    }
    @Test public void independentEndpointEditCommitsOnlyValidGuide()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody("<tv>"));
            server.enqueue(new MockResponse().setBody(xml("New")));server.start();
            EpgSource old=new EpgSource("ind","Independent","https://example.test/old",true,10,5,0);
            store.register(old);load(old.id,"Old");old=store.source(old.id);
            final EpgSource expected=old;
            File cache=new File(context.getCacheDir(),"edit-epg-test");
            EpgCoordinator coordinator=new EpgCoordinator(store,cache);
            String endpoint=server.url("/new").toString();
            assertThrows(SourceException.class,()->coordinator.editEndpoint(expected,endpoint,NOW+1,7,7));
            assertEquals(expected.endpoint,store.source(old.id).endpoint);
            assertEquals("Old",store.current(new EpgMatch(old.id,"same-id",0,false),NOW).title);
            assertEquals(1,coordinator.editEndpoint(expected,endpoint,NOW+2,7,7));
            assertEquals(endpoint,store.source(old.id).endpoint);assertEquals(5,store.source(old.id).shiftMinutes);
            assertEquals("New",store.current(new EpgMatch(old.id,"same-id",0,false),NOW).title);
            cache.delete();
        }
    }
    @Test public void manualBindingReturnsRawShiftAndCanBeReset()throws Exception{
        source("a","https://example.test/guide");store.reconcileDiscovered();
        EpgSource feed=owned("a");load(feed.id,"Current");store.configure(feed.id,"Feed",true,100,15);
        EpgCoordinator coordinator=new EpgCoordinator(store,new File(context.getCacheDir(),"mapping-test"));
        String key=key("a");coordinator.bind("a",key,feed.id,"same-id",45);
        assertEquals(45,coordinator.manualBinding("a",key).shiftMinutes);
        assertEquals(60,store.match("a",key).shiftMinutes);
        assertThrows(IllegalArgumentException.class,()->coordinator.deleteIndependent(feed.id));
        coordinator.unbind("a",key);assertNull(coordinator.manualBinding("a",key));
        assertEquals(15,store.match("a",key).shiftMinutes);
    }

    @Test public void visibleViewportKeepsInputOrderAndProviderScope()throws Exception{
        source("a","https://example.test/a.xml");source("b","https://example.test/b.xml");source("c");
        store.reconcileDiscovered();load(owned("a").id,"A");load(owned("b").id,"B");
        EpgCoordinator coordinator=new EpgCoordinator(store,new File(context.getCacheDir(),"viewport-test"));
        List<app.lunatv.player.model.StoredChannel> rows=Arrays.asList(db.channels("b",true,false).get(0),db.channels("c",true,false).get(0),db.channels("a",true,false).get(0));
        List<List<app.lunatv.player.model.EpgProgramme>> guide=coordinator.viewport(rows,NOW-HOUR,NOW+HOUR);
        assertEquals(3,guide.size());assertEquals("B",guide.get(0).get(0).title);
        assertTrue(guide.get(1).isEmpty());assertEquals("A",guide.get(2).get(0).title);
        assertThrows(IllegalArgumentException.class,()->coordinator.viewport(Collections.nCopies(17,rows.get(0)),NOW-HOUR,NOW+HOUR));
    }

    @Test public void channelDayUsesProviderScopedMatchingAndValidatesWindow()throws Exception{
        source("a","https://example.test/a.xml");source("b","https://example.test/b.xml");
        store.reconcileDiscovered();load(owned("a").id,"A");load(owned("b").id,"B");
        EpgCoordinator coordinator=new EpgCoordinator(store,new File(context.getCacheDir(),"channel-day-test"));
        app.lunatv.player.model.StoredChannel row=db.channels("b",true,false).get(0);
        assertEquals("B",coordinator.channelDay(row,NOW-HOUR,NOW+23*HOUR).get(0).title);
        assertThrows(IllegalArgumentException.class,()->coordinator.channelDay(row,NOW,NOW+28*HOUR));
    }

}
