package app.lunatv.player.data;
import android.content.Context;
import app.lunatv.player.model.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class SourceBackupServiceTest {
    private Context context;private ChannelDb db;private SourceBackupService service;private BackupFile files;
    private static char[] password(){return "Backup-12345-pass".toCharArray();}
    private static SourceConfiguration source(String id){return new SourceConfiguration(new IptvSource(id,IptvSource.Type.XTREAM,"Source "+id,"https://example.test/api?secret=synthetic",Collections.singletonMap("Authorization","Bearer synthetic")),"synthetic-user","synthetic-pass","","AUTO","PAGED");}
    @Before public void setup(){context=RuntimeEnvironment.getApplication();context.deleteDatabase("backup-test.db");db=new ChannelDb(context,"backup-test.db",SecretCipherTest.testCipher());files=new BackupFile((p,s)->PinHash.deriveUtf8(p,s,2));service=new SourceBackupService(db,files);}
    @After public void cleanup(){Thread.interrupted();db.close();context.deleteDatabase("backup-test.db");}
    private SourceBackupService.Preview preview(SourceConfiguration... rows){return service.inspect(files.seal(SourceBackupService.encode(Arrays.asList(rows)),password()),password());}
    @Test public void previewIsReadOnlyAndRestoreAddsDisabledSourcesWithoutOverwriting(){SourceConfiguration existing=new SourceConfiguration(new IptvSource("a",IptvSource.Type.M3U,"Keep","https://keep.test/list",Collections.emptyMap()),"","old-secret","","AUTO","PAGED");db.register(existing);SourceBackupService.Preview preview=preview(source("a"),source("b"));assertEquals(2,preview.total);assertEquals(1,preview.conflicts);assertEquals(1,db.sources().size());assertArrayEquals(new int[]{1,1},service.restore(preview));assertEquals("old-secret",db.configuration("a").password);assertTrue(db.sources().get(0).enabled);assertFalse(db.sources().get(1).enabled);assertTrue(db.channels("b",true,false).isEmpty());assertEquals("synthetic-pass",db.configuration("b").password);assertArrayEquals(new int[]{0,2},service.restore(preview));}
    @Test public void conflictIsRecheckedAtCommitAndForeignPreviewIsRejected(){SourceBackupService.Preview preview=preview(source("a"));assertEquals(0,preview.conflicts);db.register(source("a"));assertArrayEquals(new int[]{0,1},service.restore(preview));assertThrows(IllegalArgumentException.class,()->new SourceBackupService(db,files).restore(preview));}
    @Test public void transactionRollsBackEarlierInsertIfLaterInsertFails(){SourceBackupService.Preview preview=preview(source("a"),source("b"));db.getWritableDatabase().execSQL("CREATE TRIGGER backup_failure BEFORE INSERT ON sources WHEN NEW.id='b' BEGIN SELECT RAISE(ABORT,'synthetic failure'); END");assertThrows(RuntimeException.class,()->service.restore(preview));assertTrue(db.sources().isEmpty());}
    @Test public void cancellationRollsBackAndDoesNotActivateAnything(){SourceBackupService.Preview preview=preview(source("a"));Thread.currentThread().interrupt();try{assertThrows(java.util.concurrent.CancellationException.class,()->service.restore(preview));}finally{Thread.interrupted();}assertTrue(db.sources().isEmpty());}
    @Test public void snapshotTransfersToDifferentDeviceKeyAndPreservesIds(){db.register(source("a"));byte[] file=service.export(password());context.deleteDatabase("backup-other.db");ChannelDb other=new ChannelDb(context,"backup-other.db",new SecretCipher(create->new SecretKeySpec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8),"AES")));try{SourceBackupService target=new SourceBackupService(other,files);assertArrayEquals(new int[]{1,0},target.restore(target.inspect(file,password())));assertEquals("a",other.configuration("a").source.id);assertEquals("synthetic-pass",other.configuration("a").password);assertEquals("Bearer synthetic",other.configuration("a").source.requestHeaders.get("Authorization"));assertFalse(other.sources().get(0).enabled);}finally{other.close();context.deleteDatabase("backup-other.db");}}
    @Test public void schemaDuplicateIdsBadHeadersAndLimitsRejectBeforeMutation()throws Exception{byte[] valid=SourceBackupService.encode(Collections.singletonList(source("a")));JSONObject root=new JSONObject(new String(valid,StandardCharsets.UTF_8));JSONObject row=root.getJSONArray("sources").getJSONObject(0);root.getJSONArray("sources").put(row);byte[] duplicate=root.toString().getBytes(StandardCharsets.UTF_8);assertThrows(IllegalArgumentException.class,()->SourceBackupService.decode(duplicate));root=new JSONObject(new String(valid,StandardCharsets.UTF_8));root.put("scope","whole-app");byte[] wrong=root.toString().getBytes(StandardCharsets.UTF_8);assertThrows(IllegalArgumentException.class,()->service.inspect(files.seal(wrong,password()),password()));JSONObject bad=new JSONObject(new String(valid,StandardCharsets.UTF_8));bad.getJSONArray("sources").getJSONObject(0).getJSONObject("headers").put("X-Test","bad\r\nvalue");assertThrows(IllegalArgumentException.class,()->SourceBackupService.decode(bad.toString().getBytes(StandardCharsets.UTF_8)));List<SourceConfiguration> tooMany=new ArrayList<>();for(int i=0;i<101;i++)tooMany.add(source("s"+i));assertThrows(IllegalArgumentException.class,()->SourceBackupService.encode(tooMany));assertThrows(IllegalArgumentException.class,()->SourceBackupService.decode(new byte[]{(byte)0xff}));assertTrue(db.sources().isEmpty());}
    @Test public void unknownProtectedKeyNeverGetsReplacedDuringRestore(){SourceBackupService.Preview preview=preview(source("a"));db.additionalProtectedData(()->true);context.deleteDatabase("backup-lost.db");ChannelDb lost=new ChannelDb(context,"backup-lost.db",new SecretCipher(create->{assertFalse(create);throw new java.security.GeneralSecurityException();}));lost.additionalProtectedData(()->true);try{SourceBackupService target=new SourceBackupService(lost,files);SourceBackupService.Preview plan=target.inspect(files.seal(SourceBackupService.encode(Collections.singletonList(source("a"))),password()),password());assertThrows(SecretStorageException.class,()->target.restore(plan));assertTrue(lost.sources().isEmpty());}finally{lost.close();context.deleteDatabase("backup-lost.db");}}
    @Test public void authenticatedPayloadWithLiteralNulAndTrailingDataIsRejectedBeforePreview(){
        byte[] valid=SourceBackupService.encode(Collections.singletonList(source("a")));
        byte[] malformed=Arrays.copyOf(valid,valid.length+2);
        malformed[malformed.length-1]='x';
        assertThrows(IllegalArgumentException.class,()->service.inspect(files.seal(malformed,password()),password()));
        assertTrue(db.sources().isEmpty());
    }
}
