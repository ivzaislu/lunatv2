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
            s.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/one.ts?t=1\"}}"));
            s.enqueue(reply("{\"js\":{\"cmd\":\"ffmpeg https://example.test/one.ts?t=2\"}}"));s.start();
            SourceConfiguration c=config(s,"portal",IptvSource.Type.STALKER);service.add(c);
            StoredChannel row=service.channels().get(0);assertEquals(IptvSource.Type.STALKER,row.sourceType);
            assertEquals("",row.channel.url);
            assertTrue(service.resolve(row.sourceId,row.key).url.endsWith("t=1"));
            assertTrue(service.resolve(row.sourceId,row.key).url.endsWith("t=2"));
            assertEquals("",service.channels().get(0).channel.url);
            db.setSourceEnabled(row.sourceId,false);assertThrows(SourceException.class,()->service.resolve(row.sourceId,row.key));
            assertEquals(6,s.getRequestCount());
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

}
