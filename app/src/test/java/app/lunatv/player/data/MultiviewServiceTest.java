package app.lunatv.player.data;
import android.content.Context;
import android.content.SharedPreferences;
import app.lunatv.player.model.*;
import app.lunatv.player.playback.MultiviewSession.Ref;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class MultiviewServiceTest {
    private static final String NAME="multiview-test";private Context context;private ChannelDb db;private MultiviewService service;private MultiviewSettings settings;private SharedPreferences store;private SourceConfiguration config;
    @Before public void setup(){context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());store=context.getSharedPreferences(NAME,0);store.edit().clear().commit();settings=new MultiviewSettings(store);service=new MultiviewService(db,new SourceService(db),settings);config=SourceConfiguration.defaults(new IptvSource("source",IptvSource.Type.M3U,"Demo","https://example.test/list",Collections.emptyMap()));
        List<Channel> channels=new ArrayList<>();for(int i=0;i<105;i++)channels.add(new Channel("Channel "+i,"https://example.test/"+i+".ts","","",""));db.install(config,new Playlist(channels,Collections.emptyList(),Collections.emptyMap()));}
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    @Test public void optInPersistsQualitySeparatelyFromPlaybackAndRejectsBadStoredValue(){
        assertFalse(settings.enabled());assertEquals(MultiviewSettings.Quality.SMALL,settings.quality());settings.setEnabled(true);settings.setQuality(MultiviewSettings.Quality.HD);
        MultiviewSettings restored=new MultiviewSettings(store);assertTrue(restored.enabled());assertEquals(MultiviewSettings.Quality.HD,restored.quality());store.edit().putString("quality","invalid").commit();assertEquals(MultiviewSettings.Quality.SMALL,restored.quality());
    }
    @Test public void boundedCatalogueUsesCurrentOrderAndExcludesHiddenDisabled(){
        List<StoredChannel> first=service.page(0);assertEquals(100,first.size());assertEquals(5,service.page(100).size());assertTrue(service.page(200).isEmpty());
        db.hideChannel("source",first.get(0).key,true);assertEquals(4,service.page(100).size());assertNotEquals(first.get(0).key,service.page(0).get(0).key);db.setSourceEnabled("source",false);assertTrue(service.page(0).isEmpty());
        assertThrows(IllegalArgumentException.class,()->service.page(-1));
    }
    @Test public void resolvesFreshConfigurationAndRefusesDisabledHiddenOrDeletedChannel()throws Exception{
        StoredChannel row=service.page(0).get(0);Ref ref=new Ref(row.sourceId,row.key);assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->service.resolve(ref)).kind);settings.setEnabled(true);
        assertEquals(row.channel.url,service.resolve(ref).url);db.renameChannel("source",row.key,"Renamed");assertEquals("Renamed",service.resolve(ref).name);
        db.hideChannel("source",row.key,true);assertThrows(SourceException.class,()->service.resolve(ref));db.hideChannel("source",row.key,false);db.deleteSource("source");assertThrows(SourceException.class,()->service.resolve(ref));
    }
}
