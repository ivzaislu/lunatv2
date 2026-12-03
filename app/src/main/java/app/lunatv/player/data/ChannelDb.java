package app.lunatv.player.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.ChannelPreferences;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import app.lunatv.player.model.StoredChannel;
import app.lunatv.player.model.StoredSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.UUID;
import org.json.JSONObject;
import org.json.JSONException;

public final class ChannelDb extends SQLiteOpenHelper {
    private static final String FIELDS="name,url,group_name,tvg_id,logo,provider_id,channel_number,catchup,catchup_source,catchup_days,headers,attributes";
    public ChannelDb(Context context){this(context,"lunatv.db");}
    ChannelDb(Context context,String name){super(context,name,null,3);}
    @Override public void onConfigure(SQLiteDatabase db){db.setForeignKeyConstraintsEnabled(true);}
    @Override public void onCreate(SQLiteDatabase db){createV3(db);}
    private static void createV3(SQLiteDatabase db){
        db.execSQL("CREATE TABLE sources (id TEXT PRIMARY KEY NOT NULL, type TEXT NOT NULL, name TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, updated_at INTEGER NOT NULL DEFAULT 0, legacy_key TEXT UNIQUE)");
        db.execSQL("CREATE TABLE channels (id INTEGER PRIMARY KEY, source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, channel_key TEXT NOT NULL, name TEXT NOT NULL, url TEXT NOT NULL, group_name TEXT NOT NULL, tvg_id TEXT, logo TEXT, provider_id TEXT NOT NULL DEFAULT '', channel_number TEXT NOT NULL DEFAULT '', catchup TEXT NOT NULL DEFAULT '', catchup_source TEXT NOT NULL DEFAULT '', catchup_days INTEGER NOT NULL DEFAULT 0, headers TEXT NOT NULL DEFAULT '{}', attributes TEXT NOT NULL DEFAULT '{}', provider_order INTEGER NOT NULL DEFAULT 0, seen INTEGER NOT NULL DEFAULT 1, UNIQUE(source,channel_key))");
        db.execSQL("CREATE INDEX channels_source_group ON channels(source,group_name,provider_order)");
        db.execSQL("CREATE INDEX channels_epg ON channels(source,tvg_id)");
        db.execSQL("CREATE TABLE channel_preferences (source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, channel_key TEXT NOT NULL, favorite INTEGER NOT NULL DEFAULT 0, hidden INTEGER NOT NULL DEFAULT 0, custom_name TEXT, custom_group TEXT, sort_order INTEGER, PRIMARY KEY(source,channel_key))");
        db.execSQL("CREATE INDEX channel_favorites ON channel_preferences(source,favorite)");
        // Discovered EPG URLs can contain provider credentials; store only after secure configuration is ready.
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){
        if(oldVersion<2){
            db.execSQL("ALTER TABLE channels ADD COLUMN provider_id TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE channels ADD COLUMN channel_number TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE channels ADD COLUMN catchup TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE channels ADD COLUMN catchup_source TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE channels ADD COLUMN catchup_days INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE channels ADD COLUMN headers TEXT NOT NULL DEFAULT '{}'");
            db.execSQL("ALTER TABLE channels ADD COLUMN attributes TEXT NOT NULL DEFAULT '{}'");
            oldVersion=2;
        }
        if(oldVersion==2){
            db.execSQL("ALTER TABLE channels RENAME TO channels_v2");
            createV3(db);
            try(Cursor sources=db.rawQuery("SELECT DISTINCT source FROM channels_v2 ORDER BY source",null)){
                while(sources.moveToNext()){
                    String old=sources.getString(0),id=legacyId(db,old);
                    List<Channel> rows=new ArrayList<>();
                    try(Cursor c=db.rawQuery("SELECT "+FIELDS+" FROM channels_v2 WHERE source=? ORDER BY id",new String[]{old})){
                        while(c.moveToNext())rows.add(readChannel(c,0));
                    }
                    if(!rows.isEmpty())replaceRows(db,id,rows);
                }
            }
            db.execSQL("DROP TABLE channels_v2");
            oldVersion=3;
        }
        if(oldVersion!=newVersion)throw new IllegalStateException("Missing database migration");
    }
    private static String legacyId(SQLiteDatabase db,String endpoint){
        String key=ChannelIdentity.digest(endpoint);
        try(Cursor c=db.query("sources",new String[]{"id"},"legacy_key=?",new String[]{key},null,null,null)){
            if(c.moveToFirst())return c.getString(0);
        }
        String id=UUID.randomUUID().toString();
        ContentValues row=new ContentValues();row.put("id",id);row.put("type","M3U");row.put("name","");
        row.put("legacy_key",key);db.insertOrThrow("sources",null,row);return id;
    }
    /** Compatibility entry for current URL-based UI. Configuration secrets are not persisted by registry. */
    public void replace(String endpoint,List<Channel> channels){
        if(endpoint==null||endpoint.isEmpty()||channels==null||channels.isEmpty())throw new IllegalArgumentException("Empty import");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{replaceRows(db,legacyId(db,endpoint),channels);db.setTransactionSuccessful();}
        finally{db.endTransaction();}
    }
    public void register(IptvSource source){
        SQLiteDatabase db=getWritableDatabase();
        ContentValues row=new ContentValues();row.put("id",source.id);row.put("type",source.type.name());row.put("name",source.name);
        db.insertOrThrow("sources",null,row);
    }
    public List<StoredSource> sources(){
        List<StoredSource> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,type,name,enabled,updated_at FROM sources ORDER BY rowid",null)){
            while(c.moveToNext())out.add(new StoredSource(c.getString(0),IptvSource.Type.valueOf(c.getString(1)),c.getString(2),c.getInt(3)!=0,c.getLong(4)));
        }
        return out;
    }
    public void setSourceEnabled(String id,boolean enabled){
        ContentValues row=new ContentValues();row.put("enabled",enabled?1:0);
        getWritableDatabase().update("sources",row,"id=?",new String[]{id});
    }
    public void renameSource(String id,String name){
        ContentValues row=new ContentValues();row.put("name",name);
        getWritableDatabase().update("sources",row,"id=?",new String[]{id});
    }
    public void deleteSource(String id){getWritableDatabase().delete("sources","id=?",new String[]{id});}
    /** Only call after a successful complete fetch. Source must already exist and match type. */
    public void replace(IptvSource source,Playlist playlist){
        if(source==null||playlist==null||playlist.channels.isEmpty())throw new IllegalArgumentException("Empty import");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.query("sources",new String[]{"type"},"id=?",new String[]{source.id},null,null,null)){
                if(!c.moveToFirst()||!source.type.name().equals(c.getString(0)))throw new IllegalArgumentException("Unknown source");
            }
            replaceRows(db,source.id,playlist.channels);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    private static void replaceRows(SQLiteDatabase db,String id,List<Channel> channels){
        Map<String,Channel> assigned=ChannelIdentity.assign(channels);
        if(assigned.isEmpty())throw new IllegalArgumentException("Empty import");
        db.execSQL("UPDATE channels SET seen=0 WHERE source=?",new Object[]{id});
        int order=0;
        for(Map.Entry<String,Channel> entry:assigned.entrySet()){
            Channel c=entry.getValue();
            ContentValues row=new ContentValues();
            row.put("name",c.name);row.put("url",c.url);row.put("group_name",c.group);
            row.put("tvg_id",c.tvgId);row.put("logo",c.logo);row.put("provider_id",c.providerId);
            row.put("channel_number",c.number);row.put("catchup",c.catchup);row.put("catchup_source",c.catchupSource);
            row.put("catchup_days",c.catchupDays);row.put("headers",new JSONObject(c.headers).toString());
            row.put("attributes",new JSONObject(c.attributes).toString());row.put("provider_order",order++);row.put("seen",1);
            if(db.update("channels",row,"source=? AND channel_key=?",new String[]{id,entry.getKey()})==0){
                row.put("source",id);row.put("channel_key",entry.getKey());db.insertOrThrow("channels",null,row);
            }
        }
        db.delete("channels","source=? AND seen=0",new String[]{id});
        ContentValues stamp=new ContentValues();stamp.put("updated_at",System.currentTimeMillis());
        db.update("sources",stamp,"id=?",new String[]{id});
    }
    public void setPreferences(String sourceId,String key,ChannelPreferences prefs){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.query("channels",new String[]{"id"},"source=? AND channel_key=?",new String[]{sourceId,key},null,null,null)){
                if(!c.moveToFirst())throw new IllegalArgumentException("Unknown channel");
            }
            ContentValues row=new ContentValues();row.put("source",sourceId);row.put("channel_key",key);
            row.put("favorite",prefs.favorite?1:0);row.put("hidden",prefs.hidden?1:0);
            row.put("custom_name",prefs.customName);row.put("custom_group",prefs.customGroup);row.put("sort_order",prefs.sortOrder);
            db.insertWithOnConflict("channel_preferences",null,row,SQLiteDatabase.CONFLICT_REPLACE);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    public List<StoredChannel> channels(String sourceId,boolean includeHidden,boolean favoritesOnly){
        String sql="SELECT c.id,c.source,c.channel_key,c.name,c.url,c.group_name,c.tvg_id,c.logo,c.provider_id,c.channel_number,c.catchup,c.catchup_source,c.catchup_days,c.headers,c.attributes,p.favorite,p.hidden,p.custom_name,p.custom_group,p.sort_order FROM channels c JOIN sources s ON s.id=c.source LEFT JOIN channel_preferences p ON p.source=c.source AND p.channel_key=c.channel_key WHERE 1=1";
        List<String> args=new ArrayList<>();
        if(sourceId!=null){sql+=" AND c.source=?";args.add(sourceId);}else sql+=" AND s.enabled=1";
        if(!includeHidden)sql+=" AND COALESCE(p.hidden,0)=0";
        if(favoritesOnly)sql+=" AND p.favorite=1";
        sql+=" ORDER BY s.rowid,COALESCE(p.sort_order,c.provider_order),c.provider_order,c.id";
        List<StoredChannel> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery(sql,args.toArray(new String[0]))){
            while(c.moveToNext()){
                ChannelPreferences prefs=new ChannelPreferences(c.getInt(15)!=0,c.getInt(16)!=0,c.getString(17),c.getString(18),c.isNull(19)?null:c.getInt(19));
                out.add(new StoredChannel(c.getLong(0),c.getString(1),c.getString(2),readChannel(c,3),prefs));
            }
        }
        return out;
    }
    public List<Channel> readAll(){
        List<Channel> out=new ArrayList<>();
        for(StoredChannel row:channels(null,false,false))out.add(row.displayChannel());
        return out;
    }
    private static Channel readChannel(Cursor c,int i){
        return new Channel(c.getString(i),c.getString(i+1),c.getString(i+2),c.getString(i+3),c.getString(i+4),
            c.getString(i+5),c.getString(i+6),c.getString(i+7),c.getString(i+8),c.getInt(i+9),decode(c.getString(i+10)),decode(c.getString(i+11)));
    }
    private static Map<String,String> decode(String value){
        Map<String,String> out=new LinkedHashMap<>();
        try{
            JSONObject o=new JSONObject(value);Iterator<String> keys=o.keys();
            while(keys.hasNext()){String k=keys.next();out.put(k,o.optString(k));}
        }catch(JSONException ex){throw new IllegalStateException("Invalid stored channel metadata",ex);}
        return out;
    }
}
