package app.lunatv.player.data;
import android.content.Context;
import app.lunatv.player.playback.*;
import app.lunatv.player.ui.GuideDensity;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class SettingsBackupServiceTest {
    private Context context;private SettingsBackupService service;private BackupFile files;
    private final char[] password="test-pass-12345".toCharArray();
    private final String[] groups={"appearance","playback","epg","history","catchup","remote","parental","dvr","timeshift","reminders"};
    @Before public void setup(){context=RuntimeEnvironment.getApplication();clear();files=new BackupFile((p,s)->new byte[32]);service=new SettingsBackupService(context,files);}
    @After public void cleanup(){clear();}
    private void clear(){for(String group:groups)context.getSharedPreferences(group,0).edit().clear().commit();}
    @Test public void roundTripUsesExistingStoresAndDoesNotTouchUnlistedValues(){
        AppearanceSettings appearance=new AppearanceSettings(context.getSharedPreferences("appearance",0));
        PlaybackSettings playback=new PlaybackSettings(context.getSharedPreferences("playback",0),null);
        RemoteSettings remote=new RemoteSettings(context.getSharedPreferences("remote",0));
        EpgSettings epg=new EpgSettings(context.getSharedPreferences("epg",0));
        appearance.setDensity(GuideDensity.LARGE);appearance.setLanguage(AppLanguage.GERMAN);playback.setBufferProfile(BufferProfile.STABLE);
        remote.setAction(RemoteBinding.Key.OK,RemoteBinding.Action.GUIDE);epg.setPastDays(20);
        byte[] file=service.export(password);
        appearance.setDensity(GuideDensity.COMPACT);appearance.setLanguage(AppLanguage.ENGLISH);playback.setBufferProfile(BufferProfile.FAST);remote.reset();epg.setPastDays(2);
        context.getSharedPreferences("appearance",0).edit().putString("future_setting","keep").commit();
        context.getSharedPreferences("parental",0).edit().putString("protected","keep").commit();
        context.getSharedPreferences("dvr",0).edit().putBoolean("enabled",true).commit();
        SettingsBackupService.Preview preview=service.inspect(file,password);
        assertEquals(29,preview.count);assertEquals(GuideDensity.COMPACT,appearance.density());assertEquals(29,service.restore(preview));
        assertEquals(GuideDensity.LARGE,appearance.density());assertEquals(AppLanguage.GERMAN,appearance.language());assertEquals(BufferProfile.STABLE,playback.bufferProfile());
        assertEquals(RemoteBinding.Action.GUIDE,remote.action(RemoteBinding.Key.OK));assertEquals(20,epg.pastDays());
        assertEquals("keep",context.getSharedPreferences("appearance",0).getString("future_setting",""));
        assertEquals("keep",context.getSharedPreferences("parental",0).getString("protected",""));
        assertTrue(context.getSharedPreferences("dvr",0).getBoolean("enabled",false));
    }
    @Test public void defaultsAreExplicitAndForeignPreviewCannotRestore(){
        byte[] file=service.export(password);SettingsBackupService.Preview preview=service.inspect(file,password);
        PlaybackSettings playback=new PlaybackSettings(context.getSharedPreferences("playback",0),null);
        playback.setBufferProfile(BufferProfile.FAST);
        SettingsBackupService another=new SettingsBackupService(context,files);
        assertThrows(IllegalArgumentException.class,()->another.restore(preview));
        assertEquals(BufferProfile.FAST,playback.bufferProfile());
        service.restore(preview);assertEquals(BufferProfile.BALANCED,playback.bufferProfile());
    }
    @Test public void rejectsUnknownFieldsInvalidEnumsAndWrongScopeBeforeWriting()throws Exception{
        byte[] original=files.open(service.export(password),password);
        JSONObject root=new JSONObject(new String(original,StandardCharsets.UTF_8));
        JSONObject playback=root.getJSONObject("settings").getJSONObject("playback");
        playback.put("buffer_profile","INVALID");assertThrows(IllegalArgumentException.class,()->service.inspect(seal(root),password));
        playback.put("buffer_profile","FAST");playback.put("future_secret","unexpected");
        assertThrows(IllegalArgumentException.class,()->service.inspect(seal(root),password));
        playback.remove("future_secret");root.put("scope","sources-v1");
        assertThrows(IllegalArgumentException.class,()->service.inspect(seal(root),password));
        assertEquals(BufferProfile.BALANCED,new PlaybackSettings(context.getSharedPreferences("playback",0),null).bufferProfile());
    }
    private byte[] seal(JSONObject root){return files.seal(root.toString().getBytes(StandardCharsets.UTF_8),password);}
    @Test public void interruptedRestoreDoesNotApplySettings(){
        SettingsBackupService.Preview preview=service.inspect(service.export(password),password);
        AppearanceSettings appearance=new AppearanceSettings(context.getSharedPreferences("appearance",0));appearance.setDensity(GuideDensity.LARGE);
        Thread.currentThread().interrupt();
        try{assertThrows(java.util.concurrent.CancellationException.class,()->service.restore(preview));}finally{Thread.interrupted();}
        assertEquals(GuideDensity.LARGE,appearance.density());
    }
}
