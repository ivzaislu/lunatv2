package app.lunatv.player.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.SourceConfiguration;
import app.lunatv.player.model.StoredSource;
import okhttp3.HttpUrl;
import org.json.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Portable EPG endpoints and manual mappings; never copies guide data or device ciphertext.
 * Imported feeds start disabled. Discovered feeds are portable only when their matching owner
 * already advertises the same canonical endpoint; reconciliation cannot safely retain others.
 */
public final class EpgBackupService {
    private static final String SCOPE="epg-v1";
    private static final int MAX_FEEDS=100,MAX_BINDINGS=5000;
    private final ChannelDb owner;private final BackupFile files;
    public EpgBackupService(ChannelDb owner){this(owner,new BackupFile());}
    EpgBackupService(ChannelDb owner,BackupFile files){this.owner=owner;this.files=files;}
    public static final class Preview {
        public final int feeds,bindings;private final EpgBackupService owner;private final Snapshot snapshot;
        private Preview(EpgBackupService owner,Snapshot snapshot){this.owner=owner;this.snapshot=snapshot;feeds=snapshot.feeds.size();bindings=snapshot.bindings.size();}
    }
    private static final class Binding {
        final String source,key,feed,epg;final int shift;
        Binding(String source,String key,String feed,String epg,int shift){this.source=source;this.key=key;this.feed=feed;this.epg=epg;this.shift=shift;}
    }
    private static final class Snapshot {
        final String salt;final Map<String,String> connections;final List<EpgSource> feeds;final List<Binding> bindings;
        Snapshot(String salt,Map<String,String> connections,List<EpgSource> feeds,List<Binding> bindings){this.salt=salt;this.connections=connections;this.feeds=feeds;this.bindings=bindings;}
    }
    private static void interrupted(){if(Thread.currentThread().isInterrupted())throw new CancellationException();}
    private static String salt(){
        byte[] bytes=new byte[16];new SecureRandom().nextBytes(bytes);StringBuilder out=new StringBuilder(32);
        for(byte b:bytes)out.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));return out.toString();
    }
    public byte[] export(char[] password){
        SQLiteDatabase db=owner.getReadableDatabase();byte[] payload;db.beginTransaction();
        try{
            owner.requireExistingKey(db);String salt=salt();Map<String,String> connections=new LinkedHashMap<>();
            for(SourceConfiguration c:owner.backupConfigurations())connections.put(c.source.id,PreferenceBackupService.fingerprint(salt,c));
            try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM epg_sources",null)){c.moveToFirst();if(c.getLong(0)>MAX_FEEDS)throw new IllegalArgumentException();}
            List<EpgSource> feeds=owner.epg().sources();List<Binding> bindings=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT source,channel_key,feed,epg_id,shift_minutes FROM epg_bindings ORDER BY source,channel_key LIMIT "+(MAX_BINDINGS+1),null)){
                while(c.moveToNext()){interrupted();if(bindings.size()>=MAX_BINDINGS)throw new IllegalArgumentException();bindings.add(new Binding(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getInt(4)));}
            }
            payload=encode(new Snapshot(salt,connections,feeds,bindings));db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        try{return files.seal(payload,password);}finally{Arrays.fill(payload,(byte)0);}
    }
    private static byte[] encode(Snapshot s){
        try{
            JSONArray feeds=new JSONArray(),bindings=new JSONArray();
            for(EpgSource f:s.feeds){interrupted();feeds.put(new JSONObject().put("id",f.id).put("name",f.name).put("endpoint",f.endpoint)
                .put("owner",f.ownerSource==null?JSONObject.NULL:f.ownerSource).put("priority",f.priority).put("shift",f.shiftMinutes));}
            for(Binding b:s.bindings){interrupted();bindings.put(new JSONArray().put(b.source).put(b.key).put(b.feed).put(b.epg).put(b.shift));}
            byte[] data=new JSONObject().put("version",1).put("scope",SCOPE).put("salt",s.salt).put("connections",new JSONObject(s.connections))
                .put("feeds",feeds).put("bindings",bindings).toString().getBytes(StandardCharsets.UTF_8);
            try{decode(data);return data;}catch(RuntimeException invalid){Arrays.fill(data,(byte)0);throw invalid;}
        }catch(JSONException invalid){throw new IllegalArgumentException();}
    }
    private static String string(Object v,int max,boolean empty){
        if(!(v instanceof String)||((String)v).length()>max||(!empty&&((String)v).trim().isEmpty())||((String)v).indexOf('\0')>=0)throw new IllegalArgumentException();
        return (String)v;
    }
    private static String id(Object v){String s=string(v,256,false);if(!s.matches("[A-Za-z0-9._:-]{1,256}"))throw new IllegalArgumentException();return s;}
    private static int number(Object v,int min,int max){if(!(v instanceof Integer)||(Integer)v<min||(Integer)v>max)throw new IllegalArgumentException();return (Integer)v;}
    private static Snapshot decode(byte[] payload){
        if(payload==null||payload.length>BackupFile.MAX_PAYLOAD)throw new IllegalArgumentException();
        try{
            JSONTokener reader=new JSONTokener(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString());Object raw=reader.nextValue();
            if(!(raw instanceof JSONObject)||reader.nextClean()!=0)throw new IllegalArgumentException();
            JSONObject root=(JSONObject)raw;if(root.length()!=6||!Integer.valueOf(1).equals(root.get("version"))||!SCOPE.equals(root.get("scope")))throw new IllegalArgumentException();
            String salt=string(root.get("salt"),32,false);if(!salt.matches("[0-9a-f]{32}"))throw new IllegalArgumentException();
            JSONObject sources=root.getJSONObject("connections");if(sources.length()>SourceBackupService.MAX_SOURCES)throw new IllegalArgumentException();
            Map<String,String> connections=new LinkedHashMap<>();Iterator<String> keys=sources.keys();
            while(keys.hasNext()){String k=id(keys.next()),v=string(sources.get(k),64,false);if(!v.matches("[0-9a-f]{64}"))throw new IllegalArgumentException();connections.put(k,v);}
            JSONArray rawFeeds=root.getJSONArray("feeds"),rawBindings=root.getJSONArray("bindings");
            if(rawFeeds.length()>MAX_FEEDS||rawBindings.length()>MAX_BINDINGS)throw new IllegalArgumentException();
            List<EpgSource> feeds=new ArrayList<>();Set<String> feedIds=new HashSet<>();
            for(int i=0;i<rawFeeds.length();i++){
                interrupted();JSONObject f=rawFeeds.getJSONObject(i);if(f.length()!=6)throw new IllegalArgumentException();
                String key=id(f.get("id")),name=string(f.get("name"),1024,true),endpoint=string(f.get("endpoint"),8192,false);
                HttpUrl url=HttpUrl.parse(endpoint);if(url==null||!url.username().isEmpty()||!url.password().isEmpty()||!feedIds.add(key))throw new IllegalArgumentException();
                String source=f.isNull("owner")?null:id(f.get("owner"));
                if(source==null?key.startsWith("discovered:"):!connections.containsKey(source)||!key.equals(EpgStore.discoveredId(source,endpoint)))throw new IllegalArgumentException();
                feeds.add(new EpgSource(key,name,endpoint,false,number(f.get("priority"),Integer.MIN_VALUE,Integer.MAX_VALUE),number(f.get("shift"),-1440,1440),0,source));
            }
            List<Binding> bindings=new ArrayList<>();Set<List<String>> bound=new HashSet<>();
            for(int i=0;i<rawBindings.length();i++){
                interrupted();JSONArray b=rawBindings.getJSONArray(i);if(b.length()!=5)throw new IllegalArgumentException();
                String source=id(b.get(0)),key=string(b.get(1),8192,false),feed=id(b.get(2)),epg=string(b.get(3),8192,false);
                if(!connections.containsKey(source)||!feedIds.contains(feed)||!bound.add(Arrays.asList(source,key)))throw new IllegalArgumentException();
                bindings.add(new Binding(source,key,feed,epg,number(b.get(4),-1440,1440)));
            }
            return new Snapshot(salt,connections,feeds,bindings);
        }catch(JSONException|CharacterCodingException invalid){throw new IllegalArgumentException();}
    }
    public Preview inspect(byte[] file,char[] password){
        byte[] payload=files.open(file,password);try{return new Preview(this,decode(payload));}finally{Arrays.fill(payload,(byte)0);}
    }
    private Set<String> matching(Snapshot snapshot){
        Set<String> result=new HashSet<>();
        for(StoredSource source:owner.sources()){
            interrupted();String expected=snapshot.connections.get(source.id);if(expected==null)continue;
            SourceConfiguration current=owner.configuration(source.id);
            if(current!=null&&expected.equals(PreferenceBackupService.fingerprint(snapshot.salt,current)))result.add(source.id);
        }
        return result;
    }
    private boolean advertised(EpgSource feed,Set<String> matched){
        if(feed.ownerSource==null)return true;
        if(!matched.contains(feed.ownerSource))return false;
        for(String url:owner.epgUrls(feed.ownerSource))if(EpgStore.sameEndpoint(feed.endpoint,url))return true;
        return false;
    }
    private static boolean present(SQLiteDatabase db,String sql,String[] args){try(Cursor c=db.rawQuery(sql,args)){return c.moveToFirst();}}
    /** Result: added feeds, skipped/existing feeds, added bindings, skipped bindings.
     * Existing feeds are never overwritten. Only equivalent feed endpoints allow a binding.
     */
    public int[] restore(Preview preview){
        if(preview==null||preview.owner!=this)throw new IllegalArgumentException();
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            owner.requireExistingKey(db);Snapshot s=preview.snapshot;Set<String> matched=matching(s),usable=new HashSet<>();
            int[] result=new int[4];EpgStore store=owner.epg();
            for(EpgSource f:s.feeds){
                interrupted();if(!advertised(f,matched)){result[1]++;continue;}
                if(present(db,"SELECT 1 FROM epg_sources WHERE id=?",new String[]{f.id})){
                    EpgSource current=store.source(f.id);
                    if(Objects.equals(current.ownerSource,f.ownerSource)&&EpgStore.sameEndpoint(current.endpoint,f.endpoint))usable.add(f.id);
                    result[1]++;continue;
                }
                store.restoreFeed(db,f);usable.add(f.id);result[0]++;
            }
            for(Binding b:s.bindings){
                interrupted();if(!matched.contains(b.source)||!usable.contains(b.feed)||present(db,"SELECT 1 FROM epg_bindings WHERE source=? AND channel_key=?",new String[]{b.source,b.key})){result[3]++;continue;}
                ContentValues row=new ContentValues();row.put("source",b.source);row.put("channel_key",b.key);row.put("feed",b.feed);row.put("epg_id",b.epg);row.put("shift_minutes",b.shift);
                db.insertOrThrow("epg_bindings",null,row);result[2]++;
            }
            interrupted();db.setTransactionSuccessful();return result;
        }finally{db.endTransaction();}
    }
}
