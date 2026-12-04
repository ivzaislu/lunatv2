package app.lunatv.player.data;
import android.content.Context;
import app.lunatv.player.model.*;
import java.util.Collections;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ArchiveProgressTest {
    private static final String NAME="archive-progress-test.db";
    private static final long NOW=1700000000000L,START=NOW-7200000,END=NOW-3600000;
    private Context context;private ChannelDb db;private CatchupService service;private CatchupSettings settings;private SourceConfiguration config;private String key;
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());
        settings=new CatchupSettings(context.getSharedPreferences(NAME,0));settings.setEnabled(true);settings.setResume(true);service=new CatchupService(db,settings);
        config=SourceConfiguration.defaults(new IptvSource("source",IptvSource.Type.M3U,"Demo","https://example.test/list",Collections.emptyMap()));
        Channel channel=new Channel("Demo","https://example.test/live.ts","","","","","","default","/archive/{utc}-{duration}.m3u8",2,Collections.emptyMap(),Collections.emptyMap());
        db.install(config,new Playlist(Collections.singletonList(channel),Collections.emptyList(),Collections.emptyMap()));key=db.channels(null,false,false).get(0).key;
    }
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    @Test public void preparationAndProgressDoNotResolveProviderLinks()throws Exception{
        try(okhttp3.mockwebserver.MockWebServer server=new okhttp3.mockwebserver.MockWebServer()){
            server.start();SourceConfiguration xc=new SourceConfiguration(new IptvSource("xc",IptvSource.Type.XTREAM,"XC",server.url("/").toString(),Collections.emptyMap()),"demo","synthetic","","AUTO","PAGED");
            Channel channel=new Channel("XC",server.url("/live.ts").toString(),"","","","7","","xtream","",2,Collections.emptyMap(),Collections.emptyMap());
            db.install(xc,new Playlist(Collections.singletonList(channel),Collections.emptyList(),Collections.emptyMap()));String xcKey=db.channels("xc",false,false).get(0).key;
            CatchupPolicy.Result prepared=service.prepare(xc,xcKey,START,END,NOW);assertEquals(CatchupPolicy.Availability.AVAILABLE,prepared.availability);assertEquals("",prepared.stream.url);
            service.saveProgress(xc,xcKey,START,END,1234,NOW);assertEquals(0,server.getRequestCount());
            settings.setResume(false);assertEquals(0,service.position("xc",xcKey,START,END));settings.setResume(true);assertEquals(1234,service.position("xc",xcKey,START,END));
        }
    }
    @Test public void resumeCompletesAtProgrammeEndAndSettingsDisablePlayback()throws Exception{
        assertEquals(CatchupPolicy.Availability.AVAILABLE,service.resolve(config,key,START,END,NOW).availability);
        service.saveProgress(config,key,START,END,1234,NOW);assertEquals(1234,service.position("source",key,START,END));
        service.saveProgress(config,key,START,END,END-START,NOW);assertEquals(0,service.position("source",key,START,END));
        settings.setEnabled(false);assertEquals(SourceException.Kind.UNSUPPORTED_FORMAT,assertThrows(SourceException.class,()->service.resolve(config,key,START,END,NOW)).kind);
    }
    @Test public void oldConnectionCannotOverwriteProgress()throws Exception{
        service.saveProgress(config,key,START,END,1234,NOW);
        SourceConfiguration changed=new SourceConfiguration(config.source,"","changed","","AUTO","PAGED");db.updateConfiguration(changed);
        assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->service.saveProgress(config,key,START,END,5678,NOW)).kind);
        assertEquals(1234,service.position("source",key,START,END));
    }
    @Test public void migratesVersionEightWithoutLosingChannels(){
        db.getWritableDatabase().execSQL("DROP TABLE archive_progress");db.getWritableDatabase().setVersion(8);db.close();
        db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());assertEquals(12,db.getReadableDatabase().getVersion());assertEquals(1,db.channels(null,false,false).size());
        assertEquals(0,servicePositionAfterMigration());
    }
    private long servicePositionAfterMigration(){return new CatchupService(db).position("source",key,START,END);}
}
