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
    private final String[] groups={"appearance","playback","epg","history","catchup","remote","parental","dvr","timeshift","reminders","multiview"};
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
        assertEquals(36,preview.count);assertEquals(GuideDensity.COMPACT,appearance.density());assertEquals(36,service.restore(preview));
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
    @Test public void failedCommitCompensatesEarlierGroupsAndFailedGroup(){
        android.content.SharedPreferences appearance=context.getSharedPreferences("appearance",0);
        android.content.SharedPreferences playback=context.getSharedPreferences("playback",0);
        appearance.edit().putString("guide_density","LARGE").commit();
        playback.edit().putString("buffer_profile","STABLE").commit();
        byte[] file=service.export(password);
        appearance.edit().putString("guide_density","COMPACT").commit();
        playback.edit().putString("buffer_profile","FAST").commit();
        java.util.concurrent.atomic.AtomicBoolean fail=new java.util.concurrent.atomic.AtomicBoolean(true);
        SettingsBackupService guarded=new SettingsBackupService(group->group.equals("playback")?failing(playback,fail):context.getSharedPreferences(group,0),files);
        SettingsBackupService.Preview preview=guarded.inspect(file,password);
        assertThrows(IllegalStateException.class,()->guarded.restore(preview));
        assertEquals("COMPACT",appearance.getString("guide_density",""));assertEquals("FAST",playback.getString("buffer_profile",""));
        assertFalse(appearance.contains("language"));assertFalse(playback.contains("afr_enabled"));
    }
    private static android.content.SharedPreferences failing(android.content.SharedPreferences prefs,java.util.concurrent.atomic.AtomicBoolean fail){
        ClassLoader loader=android.content.SharedPreferences.class.getClassLoader();
        return (android.content.SharedPreferences)java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{android.content.SharedPreferences.class},(proxy,method,args)->{
            Object result=method.invoke(prefs,args);if(!method.getName().equals("edit"))return result;
            android.content.SharedPreferences.Editor real=(android.content.SharedPreferences.Editor)result;
            return java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{android.content.SharedPreferences.Editor.class},(editor,m,a)->{
                Object value=m.invoke(real,a);if(m.getName().equals("commit")&&fail.compareAndSet(true,false))return false;
                return value==real?editor:value;
            });
        });
    }

    @Test public void expandedSettingsDoNotRestoreActivationRevisionsOrDvrQuota(){
        android.content.SharedPreferences time=context.getSharedPreferences("timeshift",0),dvr=context.getSharedPreferences("dvr",0),multi=context.getSharedPreferences("multiview",0),rem=context.getSharedPreferences("reminders",0);
        time.edit().putInt("minutes",15).putInt("megabytes",256).putBoolean("enabled",true).commit();
        dvr.edit().putBoolean("resume",false).putInt("before",3).putInt("after",7).putInt("gigabytes",32).putBoolean("enabled",true).putLong("enabled_revision",12).commit();
        multi.edit().putString("quality","HD").putBoolean("enabled",true).commit();
        rem.edit().putInt("minutes",10).putBoolean("enabled",true).putLong("revision",7).commit();
        byte[] file=service.export(password);
        time.edit().clear().commit();dvr.edit().clear().putInt("gigabytes",4).putLong("enabled_revision",99).commit();
        multi.edit().clear().commit();rem.edit().clear().putLong("revision",99).commit();
        assertEquals(36,service.restore(service.inspect(file,password)));
        assertEquals(15,time.getInt("minutes",0));assertEquals(256,time.getInt("megabytes",0));
        assertEquals(3,dvr.getInt("before",0));assertEquals(7,dvr.getInt("after",0));assertFalse(dvr.getBoolean("resume",true));
        assertEquals(4,dvr.getInt("gigabytes",0));assertEquals(99,dvr.getLong("enabled_revision",0));
        assertEquals("HD",multi.getString("quality",""));assertEquals(10,rem.getInt("minutes",0));assertEquals(99,rem.getLong("revision",0));
        for(android.content.SharedPreferences prefs:Arrays.asList(time,dvr,multi,rem))assertFalse(prefs.getBoolean("enabled",false));
    }
    @Test public void v1ImportsOnlyOriginalFieldsAndUnknownVersionsFail()throws Exception{
        JSONObject root=new JSONObject(new String(files.open(service.export(password),password),StandardCharsets.UTF_8));
        JSONObject settings=root.getJSONObject("settings");for(String name:Arrays.asList("timeshift","dvr","multiview","reminders"))settings.remove(name);
        root.put("version",1).put("scope","settings-v1");
        context.getSharedPreferences("timeshift",0).edit().putInt("minutes",60).commit();
        context.getSharedPreferences("dvr",0).edit().putInt("before",12).commit();
        SettingsBackupService.Preview old=service.inspect(seal(root),password);
        assertEquals(29,old.count);assertEquals(29,service.restore(old));
        assertEquals(60,context.getSharedPreferences("timeshift",0).getInt("minutes",0));
        assertEquals(12,context.getSharedPreferences("dvr",0).getInt("before",0));
        root.put("version",2);assertThrows(IllegalArgumentException.class,()->service.inspect(seal(root),password));
    }

}
