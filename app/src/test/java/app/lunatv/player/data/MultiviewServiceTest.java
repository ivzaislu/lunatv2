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
    @Test public void metadataValidationStopsOnlyChangedPaneAndKeepsCosmeticEdits()throws Exception{
        settings.setEnabled(true);List<StoredChannel> rows=service.page(0);
        MultiviewService.Binding a=service.resolveBound(new Ref("source",rows.get(0).key)),b=service.resolveBound(new Ref("source",rows.get(1).key));
        assertTrue(service.current(a));assertTrue(service.current(b));db.renameChannel("source",rows.get(0).key,"Local rename");db.groupChannel("source",rows.get(0).key,"Local group");assertTrue(service.current(a));
        db.hideChannel("source",rows.get(0).key,true);assertFalse(service.current(a));assertTrue(service.current(b));
        db.setSourceEnabled("source",false);assertFalse(service.current(b));
    }
    @Test public void oldBindingRejectsConnectionEditAndNewResolveUsesCurrentConfiguration()throws Exception{
        settings.setEnabled(true);StoredChannel row=service.page(0).get(0);Ref ref=new Ref("source",row.key);MultiviewService.Binding old=service.resolveBound(ref);
        SourceConfiguration next=SourceConfiguration.defaults(new IptvSource("source",IptvSource.Type.M3U,"Edited","https://example.test/other-list",Collections.emptyMap()));
        db.updateConfiguration(next);assertFalse(service.current(old));MultiviewService.Binding fresh=service.resolveBound(ref);assertTrue(service.current(fresh));
        settings.setEnabled(false);assertFalse(service.current(fresh));settings.setEnabled(true);db.deleteSource("source");assertFalse(service.current(fresh));
    }
    @Test public void validationDoesNotResolveOrOpenNetworkStreamAgain()throws Exception{
        settings.setEnabled(true);StoredChannel row=service.page(0).get(0);MultiviewService.Binding binding=service.resolveBound(new Ref("source",row.key));
        for(int i=0;i<5;i++)assertTrue(service.current(binding));assertEquals(row.channel.url,binding.stream.url);assertFalse(service.current(null));
        Thread.currentThread().interrupt();try{assertFalse(service.current(binding));}finally{Thread.interrupted();}
    }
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
