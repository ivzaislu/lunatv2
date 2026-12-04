package app.lunatv.player.data;

import android.content.Context;
import android.database.Cursor;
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
public class PreferenceBackupServiceTest {
    private Context context;private ChannelDb db,other;private BackupFile files;private PreferenceBackupService service;
    private final char[] password="portable-12345-pass".toCharArray();
    private static SourceConfiguration source(String id,String endpoint){
        return new SourceConfiguration(new IptvSource(id,IptvSource.Type.M3U,"Name",endpoint,Collections.emptyMap()),"","","","AUTO","PAGED");
    }
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase("prefs-src.db");context.deleteDatabase("prefs-target.db");
        db=new ChannelDb(context,"prefs-src.db",SecretCipherTest.testCipher());other=new ChannelDb(context,"prefs-target.db",SecretCipherTest.testCipher());
        files=new BackupFile((p,s)->new byte[32]);service=new PreferenceBackupService(db,files);
        db.register(source("a","https://example.test/a"));db.register(source("b","https://example.test/b"));
        db.getWritableDatabase().execSQL("INSERT INTO channel_preferences(source,channel_key,favorite,hidden,custom_name,custom_group,sort_order) VALUES('a','ch',1,0,'Renamed','Group',7)");
        db.getWritableDatabase().execSQL("INSERT INTO channel_preferences(source,channel_key,favorite) VALUES('b','ch',1)");
        db.getWritableDatabase().execSQL("INSERT INTO vod_preferences(source,kind,parent_id,media_id,favorite,position_ms,duration_ms,last_viewed) VALUES('a','EPISODE','series','episode',1,30,100,123)");
        db.getWritableDatabase().execSQL("INSERT INTO channel_history(source,channel_key,viewed_at) VALUES('a','ch',10),('a','ch2',20)");
        db.getWritableDatabase().execSQL("INSERT INTO archive_progress(source,channel_key,start_ms,end_ms,position_ms,viewed_at) VALUES('a','ch',10,100,30,200)");
    }
    @After public void cleanup(){Thread.interrupted();db.close();other.close();context.deleteDatabase("prefs-src.db");context.deleteDatabase("prefs-target.db");}
    @Test public void matchingSourceOnlyEvenWithoutCatalogueAndNoOverwrite(){
        other.register(source("a","https://example.test/a"));other.setSourceEnabled("a",false);
        other.register(source("b","https://example.test/different"));
        PreferenceBackupService target=new PreferenceBackupService(other,files);
        PreferenceBackupService.Preview preview=target.inspect(service.export(password),password);
        assertEquals(6,preview.total);assertEquals(5,preview.eligible);
        assertEquals(0,count(other,"channel_preferences"));assertArrayEquals(new int[]{5,1},target.restore(preview));
        try(Cursor c=other.getReadableDatabase().rawQuery("SELECT favorite,custom_name,custom_group,sort_order FROM channel_preferences WHERE source='a'",null)){
            assertTrue(c.moveToFirst());assertEquals(1,c.getInt(0));assertEquals("Renamed",c.getString(1));assertEquals("Group",c.getString(2));assertEquals(7,c.getInt(3));
        }
        assertEquals(1,count(other,"vod_preferences"));assertEquals("ch2",other.history().entries().get(0).channelKey);
        assertEquals(1,count(other,"archive_progress"));assertFalse(other.sources().get(0).enabled);
        other.getWritableDatabase().execSQL("UPDATE channel_preferences SET favorite=0 WHERE source='a'");
        assertArrayEquals(new int[]{0,6},target.restore(preview));
        try(Cursor c=other.getReadableDatabase().rawQuery("SELECT favorite FROM channel_preferences WHERE source='a'",null)){assertTrue(c.moveToFirst());assertEquals(0,c.getInt(0));}
    }
    @Test public void changesAfterPreviewAndForeignPreviewCannotImport(){
        other.register(source("a","https://example.test/a"));
        PreferenceBackupService target=new PreferenceBackupService(other,files);PreferenceBackupService.Preview preview=target.inspect(service.export(password),password);
        assertThrows(IllegalArgumentException.class,()->service.restore(preview));
        other.updateConfiguration(source("a","https://example.test/changed"));
        assertArrayEquals(new int[]{0,6},target.restore(preview));assertEquals(0,count(other,"channel_preferences"));
    }
    @Test public void failedInsertRollsBackAllTables(){
        other.register(source("a","https://example.test/a"));PreferenceBackupService target=new PreferenceBackupService(other,files);
        PreferenceBackupService.Preview preview=target.inspect(service.export(password),password);
        other.getWritableDatabase().execSQL("CREATE TRIGGER backup_abort BEFORE INSERT ON vod_preferences BEGIN SELECT RAISE(ABORT,'synthetic'); END");
        assertThrows(RuntimeException.class,()->target.restore(preview));assertEquals(0,count(other,"channel_preferences"));assertEquals(0,count(other,"vod_preferences"));
    }
    @Test public void existingLiveHistoryIsNotReorderedAndCancellationWritesNothing(){
        other.register(source("a","https://example.test/a"));other.getWritableDatabase().execSQL("INSERT INTO channel_history(source,channel_key,viewed_at) VALUES('a','local',999)");
        PreferenceBackupService target=new PreferenceBackupService(other,files);PreferenceBackupService.Preview preview=target.inspect(service.export(password),password);
        Thread.currentThread().interrupt();try{assertThrows(java.util.concurrent.CancellationException.class,()->target.restore(preview));}finally{Thread.interrupted();}
        assertEquals(0,count(other,"channel_preferences"));assertArrayEquals(new int[]{3,3},target.restore(preview));assertEquals(1,count(other,"channel_history"));
    }
    private static int count(ChannelDb db,String table){try(Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM "+table,null)){c.moveToFirst();return c.getInt(0);}}
}
