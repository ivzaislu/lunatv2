package app.lunatv.player.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.SourceConfiguration;
import app.lunatv.player.model.MediaEntry;
import org.json.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.security.*;
import java.util.*;
import java.util.concurrent.CancellationException;

/** Portable user preferences; intentionally excludes catalogue URLs and provider credentials.
 * A salted connection fingerprint is inside the encrypted envelope. Imports only missing rows
 * for matching connections, even before a restored disabled source has fetched its catalogue.
 */
public final class PreferenceBackupService {
    private static final String SCOPE="preferences-v1";
    private static final int MAX_ROWS=5000,MAX_ID=8192;
    private static final String[] TABLES={"channel_preferences","vod_preferences","channel_history","archive_progress"};
    private static final String[][] COLUMNS={
        {"source","channel_key","favorite","hidden","custom_name","custom_group","sort_order"},
        {"source","kind","parent_id","media_id","favorite","completed","position_ms","duration_ms","last_viewed"},
        {"source","channel_key","viewed_at"},
        {"source","channel_key","start_ms","end_ms","position_ms","viewed_at"}
    };
    private static final int[] KEY_COUNT={2,4,2,4};
    private final ChannelDb owner;private final BackupFile files;
    public PreferenceBackupService(ChannelDb owner){this(owner,new BackupFile());}
    PreferenceBackupService(ChannelDb owner,BackupFile files){this.owner=owner;this.files=files;}
    public static final class Preview {
        public final int total,eligible;
        private final PreferenceBackupService owner;private final Snapshot snapshot;
        private Preview(PreferenceBackupService owner,Snapshot snapshot,int eligible){this.owner=owner;this.snapshot=snapshot;this.total=snapshot.count;this.eligible=eligible;}
    }
    private static final class Snapshot {
        final String salt;final Map<String,String> connections;final List<List<Object[]>> tables;final int count;
        Snapshot(String salt,Map<String,String> connections,List<List<Object[]>> tables,int count){this.salt=salt;this.connections=connections;this.tables=tables;this.count=count;}
    }
    private static void interrupted(){if(Thread.currentThread().isInterrupted())throw new CancellationException();}
    private static String hex(byte[] value){StringBuilder out=new StringBuilder(value.length*2);for(byte b:value)out.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));return out.toString();}
    private static void part(MessageDigest digest,String value){
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8);digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());digest.update(bytes);
        Arrays.fill(bytes,(byte)0);
    }
    private static String fingerprint(String salt,SourceConfiguration c){
        try{
            MessageDigest d=MessageDigest.getInstance("SHA-256");part(d,SCOPE);part(d,salt);
            part(d,c.source.id);part(d,c.source.type.name());part(d,c.source.endpoint);
            Map<String,String> sorted=new TreeMap<>(c.source.requestHeaders);part(d,Integer.toString(sorted.size()));
            for(Map.Entry<String,String> e:sorted.entrySet()){part(d,e.getKey());part(d,e.getValue());}
            part(d,c.username);part(d,c.password);part(d,c.registeredMac);part(d,c.outputFormat);part(d,c.catalogueMode);
            return hex(d.digest());
        }catch(NoSuchAlgorithmException unavailable){throw new AssertionError(unavailable);}
    }
    public byte[] export(char[] password){
        byte[] saltBytes=new byte[16];new SecureRandom().nextBytes(saltBytes);String salt=hex(saltBytes);
        SQLiteDatabase db=owner.getReadableDatabase();byte[] payload;
        db.beginTransaction();
        try{
            owner.requireExistingKey(db);Map<String,String> connections=new LinkedHashMap<>();
            for(SourceConfiguration c:owner.backupConfigurations())connections.put(c.source.id,fingerprint(salt,c));
            List<List<Object[]>> tables=new ArrayList<>();int count=0;
            for(int i=0;i<TABLES.length;i++){
                List<Object[]> rows=new ArrayList<>();tables.add(rows);
                String order=i==2?"id ASC":i==3?"viewed_at ASC,rowid ASC":"rowid ASC";
                try(Cursor cursor=db.query(TABLES[i],COLUMNS[i],null,null,null,null,order,Integer.toString(MAX_ROWS+1))){
                    while(cursor.moveToNext()){
                        interrupted();if(++count>MAX_ROWS)throw new IllegalArgumentException("Too many preferences");
                        Object[] row=new Object[COLUMNS[i].length];
                        for(int j=0;j<row.length;j++){
                            int type=cursor.getType(j);row[j]=type==Cursor.FIELD_TYPE_NULL?null:type==Cursor.FIELD_TYPE_INTEGER?cursor.getLong(j):cursor.getString(j);
                        }
                        rows.add(row);
                    }
                }
            }
            payload=encode(new Snapshot(salt,connections,tables,count));db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        try{return files.seal(payload,password);}finally{Arrays.fill(payload,(byte)0);}
    }
    private static byte[] encode(Snapshot snapshot){
        try{
            JSONObject data=new JSONObject();JSONObject sourceKeys=new JSONObject(snapshot.connections);
            for(int i=0;i<TABLES.length;i++){
                JSONArray rows=new JSONArray();for(Object[] row:snapshot.tables.get(i)){
                    JSONArray values=new JSONArray();for(Object v:row)values.put(v==null?JSONObject.NULL:v);rows.put(values);
                }data.put(TABLES[i],rows);
            }
            byte[] payload=new JSONObject().put("version",1).put("scope",SCOPE).put("salt",snapshot.salt).put("connections",sourceKeys).put("rows",data).toString().getBytes(StandardCharsets.UTF_8);
            try{decode(payload);return payload;}catch(RuntimeException invalid){Arrays.fill(payload,(byte)0);throw invalid;}
        }catch(JSONException invalid){throw new IllegalArgumentException();}
    }
    private static String string(Object v,int max,boolean empty){
        if(!(v instanceof String)||((String)v).length()>max||(!empty&&((String)v).trim().isEmpty())||((String)v).indexOf('\0')>=0)throw new IllegalArgumentException();
        return (String)v;
    }
    private static long integer(Object v,long min,long max){
        if(!(v instanceof Integer)&&!(v instanceof Long))throw new IllegalArgumentException();
        long n=((Number)v).longValue();if(n<min||n>max)throw new IllegalArgumentException();return n;
    }
    private static Object[] row(int table,JSONArray values,Map<String,String> connections)throws JSONException{
        if(values.length()!=COLUMNS[table].length)throw new IllegalArgumentException();
        Object[] r=new Object[values.length()];
        r[0]=string(values.get(0),256,false);if(!connections.containsKey(r[0]))throw new IllegalArgumentException();
        r[1]=string(values.get(1),MAX_ID,false);
        switch(table){
            case 0:
                r[2]=integer(values.get(2),0,1);r[3]=integer(values.get(3),0,1);
                r[4]=values.isNull(4)?null:string(values.get(4),200,false);
                r[5]=values.isNull(5)?null:string(values.get(5),200,true);
                r[6]=values.isNull(6)?null:integer(values.get(6),0,Integer.MAX_VALUE);break;
            case 1:
                MediaEntry.Kind kind=MediaEntry.Kind.valueOf((String)r[1]);
                r[2]=string(values.get(2),MAX_ID,true);r[3]=string(values.get(3),MAX_ID,false);
                if(kind==MediaEntry.Kind.EPISODE?((String)r[2]).trim().isEmpty():!((String)r[2]).isEmpty())throw new IllegalArgumentException();
                for(int i=4;i<=5;i++)r[i]=integer(values.get(i),0,1);
                for(int i=6;i<=8;i++)r[i]=integer(values.get(i),0,Long.MAX_VALUE);
                if((long)r[7]>0&&(long)r[6]>(long)r[7]||kind==MediaEntry.Kind.SERIES&&((long)r[5]!=0||(long)r[6]!=0||(long)r[7]!=0||(long)r[8]!=0))throw new IllegalArgumentException();
                break;
            case 2:r[2]=integer(values.get(2),1,Long.MAX_VALUE);break;
            case 3:
                r[2]=integer(values.get(2),0,Long.MAX_VALUE);r[3]=integer(values.get(3),1,Long.MAX_VALUE);
                if((long)r[3]<=(long)r[2])throw new IllegalArgumentException();
                r[4]=integer(values.get(4),0,(long)r[3]-(long)r[2]);r[5]=integer(values.get(5),1,Long.MAX_VALUE);break;
            default:throw new IllegalArgumentException();
        }
        return r;
    }
    private static Snapshot decode(byte[] payload){
        if(payload==null||payload.length>BackupFile.MAX_PAYLOAD)throw new IllegalArgumentException();
        try{
            JSONTokener reader=new JSONTokener(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString());Object raw=reader.nextValue();
            if(!(raw instanceof JSONObject)||reader.nextClean()!=0)throw new IllegalArgumentException();
            JSONObject root=(JSONObject)raw;if(root.length()!=5||!Integer.valueOf(1).equals(root.get("version"))||!SCOPE.equals(root.get("scope")))throw new IllegalArgumentException();
            String salt=string(root.get("salt"),32,false);if(!salt.matches("[0-9a-f]{32}"))throw new IllegalArgumentException();
            JSONObject sources=root.getJSONObject("connections");if(sources.length()>SourceBackupService.MAX_SOURCES)throw new IllegalArgumentException();
            Map<String,String> connections=new LinkedHashMap<>();
            Iterator<String> keys=sources.keys();while(keys.hasNext()){String id=keys.next();String value=string(sources.get(id),64,false);
                if(!id.matches("[A-Za-z0-9._:-]{1,256}")||!value.matches("[0-9a-f]{64}"))throw new IllegalArgumentException();connections.put(id,value);}
            JSONObject data=root.getJSONObject("rows");if(data.length()!=TABLES.length)throw new IllegalArgumentException();
            List<List<Object[]>> tables=new ArrayList<>();int count=0;
            for(int i=0;i<TABLES.length;i++){
                JSONArray rows=data.getJSONArray(TABLES[i]);if(rows.length()>MAX_ROWS-count||(i>=2&&rows.length()>100))throw new IllegalArgumentException();
                List<Object[]> result=new ArrayList<>();Set<List<Object>> identities=new HashSet<>();
                for(int j=0;j<rows.length();j++){interrupted();Object[] row=row(i,rows.getJSONArray(j),connections);
                    if(!identities.add(Arrays.asList(Arrays.copyOf(row,KEY_COUNT[i]))))throw new IllegalArgumentException();
                    result.add(row);count++;}
                tables.add(result);
            }
            return new Snapshot(salt,connections,tables,count);
        }catch(JSONException|CharacterCodingException invalid){throw new IllegalArgumentException();}
    }
    private Set<String> matching(Snapshot snapshot){
        Set<String> result=new HashSet<>(),present=new HashSet<>();
        for(app.lunatv.player.model.StoredSource source:owner.sources())present.add(source.id);
        for(Map.Entry<String,String> entry:snapshot.connections.entrySet()){
            interrupted();if(!present.contains(entry.getKey()))continue;
            SourceConfiguration current=owner.configuration(entry.getKey());
            if(current!=null&&entry.getValue().equals(fingerprint(snapshot.salt,current)))result.add(entry.getKey());
        }
        return result;
    }
    public Preview inspect(byte[] file,char[] password){
        byte[] payload=files.open(file,password);
        try{
            Snapshot snapshot=decode(payload);SQLiteDatabase db=owner.getReadableDatabase();db.beginTransaction();
            try{int eligible=0;Set<String> matches=matching(snapshot);
                for(List<Object[]> rows:snapshot.tables)for(Object[] row:rows)if(matches.contains(row[0]))eligible++;
                db.setTransactionSuccessful();return new Preview(this,snapshot,eligible);
            }finally{db.endTransaction();}
        }finally{Arrays.fill(payload,(byte)0);}
    }
    private static ContentValues content(int table,Object[] row){
        ContentValues values=new ContentValues();
        for(int i=0;i<row.length;i++){String key=COLUMNS[table][i];Object v=row[i];
            if(v==null)values.putNull(key);else if(v instanceof String)values.put(key,(String)v);else values.put(key,(Long)v);}
        return values;
    }
    private static boolean empty(SQLiteDatabase db,String table){try(Cursor c=db.rawQuery("SELECT 1 FROM "+table+" LIMIT 1",null)){return !c.moveToFirst();}}
    /** Preserve every existing preference. Live history imports only into an empty history
     * so its insertion/MRU order does not incorrectly supersede an existing local history.
     */
    public int[] restore(Preview preview){
        if(preview==null||preview.owner!=this)throw new IllegalArgumentException();
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            owner.requireExistingKey(db);Set<String> matches=matching(preview.snapshot);int added=0,skipped=0;
            boolean historyEmpty=empty(db,"channel_history");int archiveSlots;
            try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM archive_progress",null)){c.moveToFirst();archiveSlots=Math.max(0,100-c.getInt(0));}
            for(int i=0;i<TABLES.length;i++)for(Object[] row:preview.snapshot.tables.get(i)){
                interrupted();
                if(!matches.contains(row[0])||i==2&&!historyEmpty||i==3&&archiveSlots<=0){skipped++;continue;}
                // Explicit PK lookup avoids treating arbitrary database errors as conflicts.
                StringBuilder where=new StringBuilder();String[] args=new String[KEY_COUNT[i]];
                for(int j=0;j<args.length;j++){if(j>0)where.append(" AND ");where.append(COLUMNS[i][j]).append("=?");args[j]=row[j].toString();}
                try(Cursor c=db.query(TABLES[i],new String[]{COLUMNS[i][0]},where.toString(),args,null,null,null)){
                    if(c.moveToFirst()){skipped++;continue;}
                }
                db.insertOrThrow(TABLES[i],null,content(i,row));added++;if(i==3)archiveSlots--;
            }
            interrupted();db.setTransactionSuccessful();return new int[]{added,skipped};
        }finally{db.endTransaction();}
    }
}
