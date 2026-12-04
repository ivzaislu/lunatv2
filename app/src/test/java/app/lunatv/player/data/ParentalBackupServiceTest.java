package app.lunatv.player.data;

import android.content.Context;
import android.content.SharedPreferences;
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
public class ParentalBackupServiceTest {
    private Context context;private ChannelDb original,target;private ParentalService from,to;
    private SharedPreferences oldStore,newStore;private BackupFile files;private ParentalBackupService export,restore;
    private final char[] password="portable-12345-pass".toCharArray(),oldPin="1234".toCharArray(),newPin="5678".toCharArray();
    private static SourceConfiguration source(String endpoint){return new SourceConfiguration(new IptvSource("a",IptvSource.Type.M3U,"TV",endpoint,Collections.emptyMap()),"","","","AUTO","PAGED");}
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase("parent-backup-a.db");context.deleteDatabase("parent-backup-b.db");
        oldStore=context.getSharedPreferences("parent-backup-a",0);newStore=context.getSharedPreferences("parent-backup-b",0);
        oldStore.edit().clear().commit();newStore.edit().clear().commit();
        original=new ChannelDb(context,"parent-backup-a.db",SecretCipherTest.testCipher());target=new ChannelDb(context,"parent-backup-b.db",SecretCipherTest.testCipher());
        from=new ParentalService(oldStore,SecretCipherTest.testCipher(),(p,s)->PinHash.derive(p,s,2),()->0L);
        to=new ParentalService(newStore,SecretCipherTest.testCipher(),(p,s)->PinHash.derive(p,s,2),()->0L);
        files=new BackupFile((p,s)->new byte[32]);export=new ParentalBackupService(original,from,files);restore=new ParentalBackupService(target,to,files);
        original.register(source("https://example.test/a"));target.register(source("https://example.test/a"));
        assertEquals(ParentalService.Status.OK,from.setPin(null,oldPin,oldPin).status);
        assertEquals(ParentalService.Status.OK,from.updatePolicy(oldPin,p->p.mode(ParentalPolicy.Mode.SELECTED).ageLimit(12).unknownAge(true).rule(ParentalPolicy.Target.channel("a","blocked"),"Saved",true)).status);
    }
    @After public void cleanup(){original.close();target.close();oldStore.edit().clear().commit();newStore.edit().clear().commit();context.deleteDatabase("parent-backup-a.db");context.deleteDatabase("parent-backup-b.db");}
    @Test public void requiresDestinationPinAndNeverCopiesVerifier()throws Exception{
        byte[] file=export.export(password);
        String payload=new String(files.open(file,password),java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(payload.contains("\"hash\""));assertFalse(payload.contains("\"failures\""));assertFalse(payload.contains("\"blockedUntil\""));
        ParentalBackupService.Preview p=restore.inspect(file,password);assertEquals(1,p.rules);
        assertEquals(ParentalService.Status.INVALID,to.updatePolicy(newPin,current->restore.merge(p,current)).status);
        assertEquals(ParentalService.Status.OK,to.setPin(null,newPin,newPin).status);
        assertEquals(ParentalService.Status.WRONG,to.updatePolicy(oldPin,current->restore.merge(p,current)).status);
        assertEquals(ParentalService.Status.OK,to.updatePolicy(newPin,current->restore.merge(p,current)).status);
        assertEquals(ParentalPolicy.Mode.ALL,to.policy().mode);assertEquals(12,to.policy().maxAge);
        assertTrue(to.policy().rules.containsKey(ParentalPolicy.Target.channel("a","blocked")));
        assertEquals(ParentalService.Status.OK,to.verify(newPin).status);
    }
    @Test public void mergeKeepsStricterLocalAgeAndExistingRules(){
        to.setPin(null,newPin,newPin);to.updatePolicy(newPin,p->p.mode(ParentalPolicy.Mode.SELECTED).ageLimit(6).unknownAge(false)
            .rule(ParentalPolicy.Target.channel("a","blocked"),"Local",true).rule(ParentalPolicy.Target.channel("a","other"),"Other",true));
        ParentalBackupService.Preview p=restore.inspect(export.export(password),password);
        assertEquals(ParentalService.Status.OK,to.updatePolicy(newPin,current->restore.merge(p,current)).status);
        assertEquals(ParentalPolicy.Mode.SELECTED,to.policy().mode);assertEquals(6,to.policy().maxAge);assertTrue(to.policy().blockUnknownAge);
        assertEquals(2,to.policy().rules.size());assertEquals("Local",to.policy().rules.get(ParentalPolicy.Target.channel("a","blocked")));
    }
    @Test public void changedConnectionAbortsWithoutApplyingRules(){
        ParentalBackupService.Preview p=restore.inspect(export.export(password),password);to.setPin(null,newPin,newPin);
        target.updateConfiguration(source("https://example.test/different"));
        assertEquals(ParentalService.Status.INVALID,to.updatePolicy(newPin,current->restore.merge(p,current)).status);
        assertEquals(-1,to.policy().maxAge);assertTrue(to.policy().rules.isEmpty());assertTrue(to.required());
        assertThrows(IllegalArgumentException.class,()->export.merge(p,from.policy()));
    }
    @Test public void policyWithoutPinCannotExport(){
        assertFalse(to.required());assertThrows(IllegalArgumentException.class,()->restore.export(password));
    }
}
