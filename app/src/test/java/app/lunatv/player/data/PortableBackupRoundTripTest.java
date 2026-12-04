package app.lunatv.player.data;

import android.content.Context;
import android.content.SharedPreferences;
import app.lunatv.player.model.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import javax.crypto.spec.SecretKeySpec;
import java.util.*;
import static org.junit.Assert.*;

/** Logical restore across distinct database keys, followed by catalogue refresh. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class PortableBackupRoundTripTest {
    @Test public void sourcePreferencesGuideAndPolicyRoundTrip()throws Exception{
        Context context=RuntimeEnvironment.getApplication();
        context.deleteDatabase("portable-original.db");context.deleteDatabase("portable-target.db");
        SharedPreferences originalPin=context.getSharedPreferences("portable-original-pin",0),targetPin=context.getSharedPreferences("portable-target-pin",0);
        originalPin.edit().clear().commit();targetPin.edit().clear().commit();
        byte[] otherKey=new byte[32];Arrays.fill(otherKey,(byte)0x42);
        SecretCipher a=SecretCipherTest.testCipher(),b=new SecretCipher(create->new SecretKeySpec(otherKey,"AES"));
        ChannelDb original=new ChannelDb(context,"portable-original.db",a),target=new ChannelDb(context,"portable-target.db",b);
        char[] password="portable-12345-pass".toCharArray(),pinA="1234".toCharArray(),pinB="9876".toCharArray();
        BackupFile codec=new BackupFile((p,s)->PinHash.deriveUtf8(p,s,2));
        try{
            SourceConfiguration config=new SourceConfiguration(new IptvSource("stable-source",IptvSource.Type.M3U,"TV","https://example.test/playlist",Collections.singletonMap("Authorization","Bearer synthetic")),"","","","AUTO","PAGED");
            Playlist playlist=new Playlist(Collections.singletonList(new Channel("Channel","https://example.test/live","Provider","xml-id","")),Collections.emptyList(),Collections.emptyMap());
            original.register(config);original.replace(config.source,playlist);
            String key=original.channels(config.source.id,true,false).get(0).key;
            original.setFavorite(config.source.id,key,true);original.renameChannel(config.source.id,key,"Local name");
            assertTrue(original.history().record(config.source.id,key,123));
            original.epg().register(new EpgSource("guide","XMLTV","https://example.test/guide?token=synthetic",true,3,15,0));
            original.getWritableDatabase().execSQL("INSERT INTO epg_bindings(source,channel_key,feed,epg_id,shift_minutes) VALUES(?,?,?,?,?)",new Object[]{config.source.id,key,"guide","xml-id",5});
            ParentalService oldParental=new ParentalService(originalPin,a,(p,s)->PinHash.derive(p,s,2),()->0L);
            ParentalService newParental=new ParentalService(targetPin,b,(p,s)->PinHash.derive(p,s,2),()->0L);
            assertEquals(ParentalService.Status.OK,oldParental.setPin(null,pinA,pinA).status);
            assertEquals(ParentalService.Status.OK,oldParental.updatePolicy(pinA,p->p.mode(ParentalPolicy.Mode.SELECTED).rule(ParentalPolicy.Target.channel(config.source.id,key),"Local name",true)).status);
            byte[] sources=new SourceBackupService(original,codec).export(password),prefs=new PreferenceBackupService(original,codec).export(password),
                guide=new EpgBackupService(original,codec).export(password),rules=new ParentalBackupService(original,oldParental,codec).export(password);
            SourceBackupService sb=new SourceBackupService(target,codec);assertArrayEquals(new int[]{1,0},sb.restore(sb.inspect(sources,password)));
            assertFalse(target.sources().get(0).enabled);assertEquals("Bearer synthetic",target.configuration(config.source.id).source.requestHeaders.get("Authorization"));
            PreferenceBackupService pb=new PreferenceBackupService(target,codec);assertArrayEquals(new int[]{2,0},pb.restore(pb.inspect(prefs,password)));
            EpgBackupService eb=new EpgBackupService(target,codec);assertArrayEquals(new int[]{1,0,1,0},eb.restore(eb.inspect(guide,password)));
            assertFalse(target.epg().source("guide").enabled);assertNotNull(target.epg().manualBinding(config.source.id,key));
            assertEquals(ParentalService.Status.OK,newParental.setPin(null,pinB,pinB).status);
            ParentalBackupService rb=new ParentalBackupService(target,newParental,codec);ParentalBackupService.Preview rp=rb.inspect(rules,password);
            assertEquals(ParentalService.Status.OK,newParental.updatePolicy(pinB,p->rb.merge(rp,p)).status);
            assertTrue(newParental.policy().rules.containsKey(ParentalPolicy.Target.channel(config.source.id,key)));
            assertEquals(ParentalPolicy.Mode.ALL,newParental.policy().mode);
            target.setSourceEnabled(config.source.id,true);target.replace(config.source,playlist);
            StoredChannel channel=target.channels(config.source.id,true,false).get(0);
            assertEquals(key,channel.key);assertTrue(channel.preferences.favorite);assertEquals("Local name",channel.displayChannel().name);
            assertEquals(key,target.history().entries().get(0).channelKey);
            assertEquals(ParentalService.Status.OK,newParental.verify(pinB).status);
        }finally{
            original.close();target.close();originalPin.edit().clear().commit();targetPin.edit().clear().commit();
            context.deleteDatabase("portable-original.db");context.deleteDatabase("portable-target.db");
        }
    }
}
