package app.lunatv.player.data;

import android.content.Context;
import app.lunatv.player.model.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class EpgBackupServiceTest {
    private Context context;private ChannelDb original,target;private BackupFile files;private EpgBackupService export,restore;
    private final char[] password="portable-12345-pass".toCharArray();
    private static SourceConfiguration source(String endpoint){return new SourceConfiguration(new IptvSource("a",IptvSource.Type.M3U,"TV",endpoint,Collections.emptyMap()),"","","","AUTO","PAGED");}
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase("epg-backup-a.db");context.deleteDatabase("epg-backup-b.db");
        original=new ChannelDb(context,"epg-backup-a.db",SecretCipherTest.testCipher());target=new ChannelDb(context,"epg-backup-b.db",SecretCipherTest.testCipher());
        files=new BackupFile((p,s)->new byte[32]);export=new EpgBackupService(original,files);restore=new EpgBackupService(target,files);
        original.register(source("https://example.test/a"));original.epg().register(new EpgSource("guide","Guide","https://example.test/xml?token=synthetic",true,4,60,0));
        original.getWritableDatabase().execSQL("INSERT INTO epg_bindings(source,channel_key,feed,epg_id,shift_minutes) VALUES('a','ch','guide','xml-channel',-30)");
    }
    @After public void cleanup(){Thread.interrupted();original.close();target.close();context.deleteDatabase("epg-backup-a.db");context.deleteDatabase("epg-backup-b.db");}
    private EpgBackupService.Preview preview(){return restore.inspect(export.export(password),password);}
    @Test public void independentFeedIsDisabledAndBindingRestoresBeforeCatalogue(){
        target.register(source("https://example.test/a"));target.setSourceEnabled("a",false);
        EpgBackupService.Preview p=preview();assertEquals(1,p.feeds);assertEquals(1,p.bindings);assertTrue(target.epg().sources().isEmpty());
        assertArrayEquals(new int[]{1,0,1,0},restore.restore(p));EpgSource f=target.epg().source("guide");
        assertFalse(f.enabled);assertEquals(0,f.updatedAt);assertEquals(4,f.priority);assertEquals(60,f.shiftMinutes);assertEquals("https://example.test/xml?token=synthetic",f.endpoint);
        assertNotNull(target.epg().manualBinding("a","ch"));assertArrayEquals(new int[]{0,1,0,1},restore.restore(p));
    }
    @Test public void differentEndpointAndChangedConnectionDoNotAttachMapping(){
        target.register(source("https://example.test/a"));EpgBackupService.Preview p=preview();
        target.epg().register(new EpgSource("guide","Keep","https://example.test/other",true,8,0,0));
        assertArrayEquals(new int[]{0,1,0,1},restore.restore(p));assertNull(target.epg().manualBinding("a","ch"));
        target.epg().delete("guide");target.updateConfiguration(source("https://example.test/different"));
        assertArrayEquals(new int[]{1,0,0,1},restore.restore(p));assertNull(target.epg().manualBinding("a","ch"));
    }
    @Test public void absentSourceAndExistingEquivalentFeedKeepLocalValues(){
        EpgBackupService.Preview p=preview();assertArrayEquals(new int[]{1,0,0,1},restore.restore(p));
        target.register(source("https://example.test/a"));target.epg().configure("guide","Local",true,9,-15);
        assertArrayEquals(new int[]{0,1,1,0},restore.restore(p));assertTrue(target.epg().source("guide").enabled);assertEquals(9,target.epg().source("guide").priority);
    }
    @Test public void failureRollsBackFeedsAndBindingsAndForeignPreviewIsRejected(){
        target.register(source("https://example.test/a"));EpgBackupService.Preview p=preview();
        assertThrows(IllegalArgumentException.class,()->export.restore(p));
        target.getWritableDatabase().execSQL("CREATE TRIGGER epg_backup_abort BEFORE INSERT ON epg_bindings BEGIN SELECT RAISE(ABORT,'synthetic'); END");
        assertThrows(RuntimeException.class,()->restore.restore(p));assertTrue(target.epg().sources().isEmpty());
    }
    @Test public void interruptedRestoreDoesNotWrite(){
        target.register(source("https://example.test/a"));EpgBackupService.Preview p=preview();Thread.currentThread().interrupt();
        try{assertThrows(java.util.concurrent.CancellationException.class,()->restore.restore(p));}finally{Thread.interrupted();}
        assertTrue(target.epg().sources().isEmpty());
    }
    private static void advertise(ChannelDb db,String endpoint){
        SourceConfiguration config=db.configuration("a");
        db.replace(config.source,new Playlist(Collections.singletonList(new Channel("TV","https://example.test/live","Group","id","")),
            Collections.singletonList(endpoint),Collections.emptyMap()));
    }
    @Test public void discoveredFeedRequiresMatchingAdvertisedEndpoint(){
        String endpoint="https://example.test/discovered?token=synthetic";
        advertise(original,endpoint);original.epg().reconcileDiscovered();
        String id=EpgStore.discoveredId("a",endpoint);
        original.epg().configure(id,"Saved discovered",true,12,120);
        original.getWritableDatabase().execSQL("INSERT INTO epg_bindings(source,channel_key,feed,epg_id,shift_minutes) VALUES(?,?,?,?,?)",new Object[]{"a","ch2",id,"xml2",15});
        target.register(source("https://example.test/a"));
        EpgBackupService.Preview p=preview();
        assertArrayEquals(new int[]{1,1,1,1},restore.restore(p));assertNull(target.epg().manualBinding("a","ch2"));
        advertise(target,endpoint);
        assertArrayEquals(new int[]{1,1,1,1},restore.restore(p));
        EpgSource restored=target.epg().source(id);assertFalse(restored.enabled);assertEquals("a",restored.ownerSource);assertEquals(120,restored.shiftMinutes);
        target.epg().reconcileDiscovered();assertEquals(12,target.epg().source(id).priority);assertNotNull(target.epg().manualBinding("a","ch2"));
    }
    @Test public void discoveredFeedFromDifferentOwnerConnectionIsNotImported(){
        String endpoint="https://example.test/discovered";
        advertise(original,endpoint);original.epg().reconcileDiscovered();
        target.register(source("https://example.test/other"));advertise(target,endpoint);
        assertArrayEquals(new int[]{1,1,0,1},restore.restore(preview()));
        assertEquals(1,target.epg().sources().size());
    }

}
