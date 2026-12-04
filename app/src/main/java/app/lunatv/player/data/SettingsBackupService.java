package app.lunatv.player.data;

import android.content.Context;
import android.content.SharedPreferences;
import app.lunatv.player.playback.*;
import app.lunatv.player.ui.GuideDensity;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Predicate;
import org.json.*;

/** Portable allow-listed settings backup. No credentials, policy state or scheduler revisions.
 * Separate from the source envelope. Each preference file commits synchronously; compensation
 * on failure is best effort, not a crash-atomic transaction across Android preference files.
 * Called from the single backup screen worker after explicit management authorization.
 */
public final class SettingsBackupService {
    private static final String SCOPE_V1="settings-v1",SCOPE_V2="settings-v2";
    private final java.util.function.Function<String,SharedPreferences> stores;
    private final BackupFile files;
    private static final class Field {
        final String group,key;final Object fallback;final Predicate<Object> valid;
        Field(String group,String key,Object fallback,Predicate<Object> valid){this.group=group;this.key=key;this.fallback=fallback;this.valid=valid;}
    }
    private static Field bool(String g,String k,boolean fallback){return new Field(g,k,fallback,v->v instanceof Boolean);}
    private static Field range(String g,String k,int fallback,int min,int max){return new Field(g,k,fallback,v->v instanceof Integer&&(Integer)v>=min&&(Integer)v<=max);}
    private static Field choice(String g,String k,int fallback,int... choices){
        return new Field(g,k,fallback,v->{if(!(v instanceof Integer))return false;for(int n:choices)if(n==(Integer)v)return true;return false;});
    }
    private static <T extends Enum<T>> Field option(String g,String k,T fallback,Class<T> type){
        return new Field(g,k,fallback.name(),v->{if(!(v instanceof String))return false;try{Enum.valueOf(type,(String)v);return true;}catch(IllegalArgumentException ex){return false;}});
    }
    private static final List<Field> V1=schema(),V2=expanded();
    private static List<Field> expanded(){
        List<Field> fields=new ArrayList<>(V1);
        Collections.addAll(fields,choice("timeshift","minutes",30,5,15,30,60),choice("timeshift","megabytes",512,128,256,512,1024),
            bool("dvr","resume",true),range("dvr","before",0,0,30),range("dvr","after",0,0,30),
            option("multiview","quality",MultiviewSettings.Quality.SMALL,MultiviewSettings.Quality.class),choice("reminders","minutes",5,0,1,5,10));
        return Collections.unmodifiableList(fields);
    }
    private static List<Field> schema(){
        List<Field> s=new ArrayList<>(Arrays.asList(
            option("appearance","guide_density",GuideDensity.NORMAL,GuideDensity.class),
            option("appearance","language",AppLanguage.SYSTEM,AppLanguage.class),
            bool("appearance","channel_logos",true),bool("appearance","programme_artwork",true),
            option("playback","buffer_profile",BufferProfile.BALANCED,BufferProfile.class),
            option("playback","picture_mode",PictureMode.FIT,PictureMode.class),
            bool("playback","afr_enabled",false),
            option("playback","audio_output",AudioOutputMode.AUTO,AudioOutputMode.class),
            new Field("playback","audio_language","AUTO",v->v instanceof String&&!"OFF".equals(v)&&isEnum(TrackLanguage.class,(String)v)),
            option("playback","subtitle_language",TrackLanguage.AUTO,TrackLanguage.class),
            option("playback","vod_quality",VodQuality.AUTO,VodQuality.class),
            choice("playback","osd_timeout",5,0,3,5,10,15),choice("playback","osd_opacity",95,60,80,95,100),
            range("playback","osd_actions",OsdPreferences.ALL,0,OsdPreferences.ALL),bool("playback","osd_on_tune",true),
            range("epg","interval_hours",12,0,168),range("epg","past_days",7,0,30),range("epg","future_days",7,1,30),
            bool("history","enabled",true),bool("catchup","resume",true),bool("catchup","enabled",true)
        ));
        for(RemoteBinding.Key k:RemoteBinding.Key.values())s.add(option("remote",k.name(),k.defaultAction,RemoteBinding.Action.class));
        return Collections.unmodifiableList(s);
    }
    private static <T extends Enum<T>> boolean isEnum(Class<T> type,String value){try{Enum.valueOf(type,value);return true;}catch(IllegalArgumentException ex){return false;}}
    public static final class IncompleteRestoreException extends IllegalStateException {
        IncompleteRestoreException(){super("Settings restore incomplete");}
    }
    public static final class Preview {
        public final int count;
        private final SettingsBackupService owner;private final Map<Field,Object> values;
        private Preview(SettingsBackupService owner,Map<Field,Object> values){this.owner=owner;this.values=Collections.unmodifiableMap(new LinkedHashMap<>(values));count=values.size();}
    }
    public SettingsBackupService(Context context){this(context,new BackupFile());}
    SettingsBackupService(Context context,BackupFile files){this(group->context.getApplicationContext().getSharedPreferences(group,Context.MODE_PRIVATE),files);}
    SettingsBackupService(java.util.function.Function<String,SharedPreferences> stores,BackupFile files){this.stores=stores;this.files=files;}
    private SharedPreferences prefs(String group){return stores.apply(group);}
    private static void interrupted(){if(Thread.currentThread().isInterrupted())throw new CancellationException();}
    public byte[] export(char[] password){
        Map<Field,Object> values=new LinkedHashMap<>();
        Map<String,Map<String,?>> snapshots=new HashMap<>();
        for(Field field:V2){interrupted();Map<String,?> snapshot=snapshots.get(field.group);if(snapshot==null){snapshot=prefs(field.group).getAll();snapshots.put(field.group,snapshot);}
            Object value=snapshot.containsKey(field.key)?snapshot.get(field.key):field.fallback;
            if(!field.valid.test(value))throw new IllegalArgumentException("Invalid stored setting");
            values.put(field,value);
        }
        byte[] payload=encode(values);
        try{return files.seal(payload,password);}finally{Arrays.fill(payload,(byte)0);}
    }
    public Preview inspect(byte[] file,char[] password){
        byte[] payload=files.open(file,password);
        try{return new Preview(this,decode(payload));}finally{Arrays.fill(payload,(byte)0);}
    }
    private static byte[] encode(Map<Field,Object> values){
        try{
            JSONObject groups=new JSONObject();
            for(Map.Entry<Field,Object> row:values.entrySet()){
                Field f=row.getKey();JSONObject group=groups.optJSONObject(f.group);
                if(group==null){group=new JSONObject();groups.put(f.group,group);}
                group.put(f.key,row.getValue());
            }
            return new JSONObject().put("version",2).put("scope",SCOPE_V2).put("settings",groups).toString().getBytes(StandardCharsets.UTF_8);
        }catch(JSONException ex){throw new IllegalArgumentException();}
    }
    private static Map<Field,Object> decode(byte[] payload){
        if(payload==null||payload.length>BackupFile.MAX_PAYLOAD)throw new IllegalArgumentException();
        try{
            JSONTokener reader=new JSONTokener(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString());
            Object parsed=reader.nextValue();
            if(!(parsed instanceof JSONObject)||reader.nextClean()!=0)throw new IllegalArgumentException();
            JSONObject root=(JSONObject)parsed;
            if(root.length()!=3)throw new IllegalArgumentException();
            Object version=root.get("version"),scope=root.get("scope");List<Field> schema;
            if(Integer.valueOf(1).equals(version)&&SCOPE_V1.equals(scope))schema=V1;
            else if(Integer.valueOf(2).equals(version)&&SCOPE_V2.equals(scope))schema=V2;
            else throw new IllegalArgumentException();
            JSONObject groups=root.getJSONObject("settings");
            Map<Field,Object> result=new LinkedHashMap<>();Map<String,Integer> expected=new LinkedHashMap<>();
            for(Field f:schema){interrupted();Object v=groups.getJSONObject(f.group).get(f.key);if(!f.valid.test(v))throw new IllegalArgumentException();result.put(f,v);expected.put(f.group,expected.getOrDefault(f.group,0)+1);}
            if(groups.length()!=expected.size())throw new IllegalArgumentException();
            for(Map.Entry<String,Integer> e:expected.entrySet())if(groups.getJSONObject(e.getKey()).length()!=e.getValue())throw new IllegalArgumentException();
            return result;
        }catch(JSONException|CharacterCodingException ex){throw new IllegalArgumentException();}
    }
    /** Explicit replacement of supported values only. Unlisted preferences are never cleared. */
    public synchronized int restore(Preview preview){
        if(preview==null||preview.owner!=this)throw new IllegalArgumentException();
        Map<String,Map<Field,Object>> groups=new LinkedHashMap<>(),previous=new LinkedHashMap<>();
        for(Map.Entry<Field,Object> row:preview.values.entrySet()){
            Field f=row.getKey();groups.computeIfAbsent(f.group,k->new LinkedHashMap<>()).put(f,row.getValue());
        }
        for(Map.Entry<String,Map<Field,Object>> group:groups.entrySet()){
            Map<String,?> raw=prefs(group.getKey()).getAll();Map<Field,Object> old=new LinkedHashMap<>();
            for(Field f:group.getValue().keySet()){
                Object v=raw.get(f.key);if(v!=null&&!f.valid.test(v))throw new IllegalArgumentException("Invalid existing setting");old.put(f,v);
            }
            previous.put(group.getKey(),old);
        }
        List<String> attempted=new ArrayList<>();
        try{
            for(Map.Entry<String,Map<Field,Object>> group:groups.entrySet()){
                interrupted();attempted.add(group.getKey());
                if(!write(group.getKey(),group.getValue()))throw new IllegalStateException("Settings commit failed");
                interrupted();
            }
            return preview.count;
        }catch(RuntimeException failure){
            // A failed commit may already have modified the in-memory preference map.
            Collections.reverse(attempted);boolean rollback=true;
            // Commit may wait for Android disk IO. Do not let an already-set interrupt prevent compensation.
            boolean cancelled=Thread.interrupted();
            try{for(String group:attempted)try{rollback=write(group,previous.get(group))&&rollback;}catch(RuntimeException ex){rollback=false;}}
            finally{if(cancelled)Thread.currentThread().interrupt();}
            if(!rollback)throw new IncompleteRestoreException();
            throw failure;
        }
    }
    private boolean write(String group,Map<Field,Object> values){
        SharedPreferences.Editor editor=prefs(group).edit();
        for(Map.Entry<Field,Object> row:values.entrySet()){
            String key=row.getKey().key;Object v=row.getValue();
            if(v==null)editor.remove(key);else if(v instanceof String)editor.putString(key,(String)v);
            else if(v instanceof Boolean)editor.putBoolean(key,(Boolean)v);
            else editor.putInt(key,(Integer)v);
        }
        return editor.commit();
    }
}
