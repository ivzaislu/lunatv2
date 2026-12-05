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
import app.lunatv.player.model.SourceConfiguration;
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
    private volatile Runnable dvrChanged=()->{};
    private java.util.function.BooleanSupplier additionalProtected=()->false;
    public void additionalProtectedData(java.util.function.BooleanSupplier present){additionalProtected=present;}
    public void onDvrChanged(Runnable listener){dvrChanged=listener;}

    private static final String FIELDS="name,url,group_name,tvg_id,logo,provider_id,channel_number,catchup,catchup_source,catchup_days,headers,attributes";
    private final ProtectedRecords records;
    private final SecretCipher cipher;
    public ChannelDb(Context context){this(context,"lunatv.db",new SecretCipher(new AndroidSecretKeys()));}
    ChannelDb(Context context,String name,SecretCipher cipher){
        super(context,name,null,12);this.cipher=cipher;this.records=new ProtectedRecords(cipher);
        // Long, atomic EPG imports must not monopolize the connection pool used by Live readers.
        // Named app-private databases support WAL; leave in-memory databases on their native journal.
        if(name!=null&&!name.equals(":memory:"))setWriteAheadLoggingEnabled(true);
    }
    @Override public void onConfigure(SQLiteDatabase db){
        db.setForeignKeyConstraintsEnabled(true);
        try(Cursor result=db.rawQuery("PRAGMA secure_delete=ON",null)){
            if(!result.moveToFirst()||result.getInt(0)!=1)
                throw new IllegalStateException("SQLite secure deletion unavailable");
        }
    }
    @Override public void onCreate(SQLiteDatabase db){createV3(db);addV4(db);VodStore.create(db);EpgStore.create(db);EpgStore.addOwnership(db);HistoryStore.create(db);ArchiveProgress.create(db);DvrService.create(db);DvrService.createPlayback(db);ReminderService.create(db);}
    public ReminderService reminders(ReminderSettings settings){return new ReminderService(this,cipher,settings);}
    public ParentalService parental(android.content.SharedPreferences store){return new ParentalService(store,cipher,()->requireExistingKey(getReadableDatabase()));}
    public DvrService dvr(DvrSettings settings){return new DvrService(this,cipher,settings);}
    public EpgStore epg(){return new EpgStore(this,cipher);}
    public VodStore vod(){return new VodStore(this,cipher);}
    public HistoryStore history(){return new HistoryStore(this);}
    private static void addV4(SQLiteDatabase db){
        db.execSQL("ALTER TABLE sources ADD COLUMN protected_config BLOB");
        db.execSQL("ALTER TABLE sources ADD COLUMN protected_epg BLOB");
        db.execSQL("ALTER TABLE channels ADD COLUMN protected_payload BLOB");
    }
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
        Map<String,String> recoveredEndpoints=new LinkedHashMap<>();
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
                    recoveredEndpoints.put(id,old);
                    List<Channel> rows=new ArrayList<>();
                    try(Cursor c=db.rawQuery("SELECT "+FIELDS+" FROM channels_v2 WHERE source=? ORDER BY id",new String[]{old})){
                        while(c.moveToNext())rows.add(readChannel(c,0));
                    }
                    if(!rows.isEmpty())replaceRows(db,id,rows,false);
                }
            }
            db.execSQL("DROP TABLE channels_v2");
            oldVersion=3;
        }
        if(oldVersion==3){
            addV4(db);
            try(Cursor c=db.rawQuery("SELECT id,source,channel_key,"+FIELDS+" FROM channels ORDER BY id",null)){
                while(c.moveToNext()){
                    ContentValues row=new ContentValues();
                    row.put("protected_payload",records.channel(c.getString(1),c.getString(2),readChannel(c,3)));
                    clearSensitive(row);
                    db.update("channels",row,"id=?",new String[]{Long.toString(c.getLong(0))});
                }
            }
            for(Map.Entry<String,String> e:recoveredEndpoints.entrySet()){
                IptvSource source=new IptvSource(e.getKey(),IptvSource.Type.M3U,"",e.getValue(),Collections.emptyMap());
                saveConfig(db,SourceConfiguration.defaults(source));
            }
            oldVersion=4;
        }
        if(oldVersion==4){VodStore.create(db);oldVersion=5;}
        if(oldVersion==5){EpgStore.create(db);oldVersion=6;}
        if(oldVersion==6){EpgStore.addOwnership(db);oldVersion=7;}
        if(oldVersion==7){HistoryStore.create(db);oldVersion=8;}
        if(oldVersion==8){ArchiveProgress.create(db);oldVersion=9;}
        if(oldVersion==9){DvrService.create(db);oldVersion=10;}
        if(oldVersion==10){DvrService.createPlayback(db);oldVersion=11;}
        if(oldVersion==11){ReminderService.create(db);oldVersion=12;}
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
    /** Compatibility entry for current URL-based UI. */
    public void replace(String endpoint,List<Channel> channels){
        replaceLegacy(endpoint,new Playlist(channels,Collections.emptyList(),Collections.emptyMap()),false);
    }
    public void replace(String endpoint,Playlist playlist){replaceLegacy(endpoint,playlist,true);}
    private void replaceLegacy(String endpoint,Playlist playlist,boolean updateEpg){
        if(endpoint==null||endpoint.isEmpty()||playlist==null||playlist.channels.isEmpty())throw new IllegalArgumentException("Empty import");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            requireExistingKey(db);
            String id=legacyId(db,endpoint);
            if(!hasConfig(db,id)){
                saveConfig(db,SourceConfiguration.defaults(new IptvSource(id,IptvSource.Type.M3U,"",endpoint,Collections.emptyMap())));
            }
            replaceRows(db,id,playlist.channels,true);
            if(updateEpg)saveEpg(db,id,playlist.epgUrls);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    void requireExistingKey(SQLiteDatabase db){
        if(additionalProtected.getAsBoolean()){cipher.requireExistingKey();return;}
        try(Cursor c=db.rawQuery("SELECT 1 FROM sources WHERE protected_config IS NOT NULL OR protected_epg IS NOT NULL LIMIT 1",null)){
            if(c.moveToFirst()){cipher.requireExistingKey();return;}
        }
        try(Cursor c=db.rawQuery("SELECT 1 FROM channels WHERE protected_payload IS NOT NULL LIMIT 1",null)){
            if(c.moveToFirst()){cipher.requireExistingKey();return;}
        }
        try(Cursor c=db.rawQuery("SELECT 1 FROM vod_items LIMIT 1",null)){
            if(c.moveToFirst()){cipher.requireExistingKey();return;}
        }
        try(Cursor c=db.rawQuery("SELECT 1 FROM epg_sources LIMIT 1",null)){
            if(c.moveToFirst())cipher.requireExistingKey();
        }
        try(Cursor c=db.rawQuery("SELECT 1 FROM dvr_jobs LIMIT 1",null)){
            if(c.moveToFirst())cipher.requireExistingKey();
        }
        try(Cursor c=db.rawQuery("SELECT 1 FROM programme_reminders LIMIT 1",null)){if(c.moveToFirst())cipher.requireExistingKey();}
    }
    private static boolean hasConfig(SQLiteDatabase db,String id){
        try(Cursor c=db.query("sources",new String[]{"protected_config"},"id=?",new String[]{id},null,null,null)){
            return c.moveToFirst()&&!c.isNull(0);
        }
    }
    private void saveConfig(SQLiteDatabase db,SourceConfiguration config){
        ContentValues row=new ContentValues();row.put("protected_config",records.configuration(config));
        if(db.update("sources",row,"id=? AND type=?",new String[]{config.source.id,config.source.type.name()})!=1)
            throw new IllegalArgumentException("Unknown source");
    }
    private void saveEpg(SQLiteDatabase db,String id,List<String> urls){
        ContentValues row=new ContentValues();row.put("protected_epg",records.epg(id,urls));
        if(db.update("sources",row,"id=?",new String[]{id})!=1)throw new IllegalArgumentException("Unknown source");
    }
    public void install(SourceConfiguration config,Playlist playlist){
        if(playlist==null||playlist.channels.isEmpty())throw new IllegalArgumentException("Empty import");
        IptvSource source=config.source;SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            requireExistingKey(db);
            insertSource(db,config);replaceRows(db,source.id,playlist.channels,true);saveEpg(db,source.id,playlist.epgUrls);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();dvrChanged.run();}
    }
    private void insertSource(SQLiteDatabase db,SourceConfiguration config){
        IptvSource source=config.source;ContentValues row=new ContentValues();
        row.put("id",source.id);row.put("type",source.type.name());row.put("name",source.name);
        row.put("protected_config",records.configuration(config));db.insertOrThrow("sources",null,row);
    }
    public void replaceIfCurrent(SourceConfiguration config,Playlist playlist)throws SourceException{writeIfCurrent(config,playlist,false);}
    void mergeIfCurrent(SourceConfiguration config,Playlist playlist)throws SourceException{writeIfCurrent(config,playlist,true);}
    private void writeIfCurrent(SourceConfiguration config,Playlist playlist,boolean merge)throws SourceException{
        if(playlist==null||playlist.channels.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.query("sources",new String[]{"type","name","enabled","protected_config"},"id=?",new String[]{config.source.id},null,null,null)){
                if(!c.moveToFirst()||c.getInt(2)==0||c.isNull(3))throw new SourceException(SourceException.Kind.CANCELLED);
                SourceConfiguration current=records.configuration(config.source.id,IptvSource.Type.valueOf(c.getString(0)),c.getString(1),c.getBlob(3));
                if(!SourceService.sameConnection(config,current))throw new SourceException(SourceException.Kind.CANCELLED);
            }
            requireExistingKey(db);replaceRows(db,config.source.id,playlist.channels,true,merge);if(!merge)saveEpg(db,config.source.id,playlist.epgUrls);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();dvrChanged.run();}
    }
    /** Commit a verified connection edit without replacing source identity or local preferences. */
    void editVerified(StoredSource expected,SourceConfiguration old,SourceConfiguration next,Playlist playlist)throws SourceException{
        if(expected==null||next==null||!expected.id.equals(next.source.id)||expected.type!=next.source.type)
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        if(playlist==null||(playlist.channels.isEmpty()&&next.source.type!=IptvSource.Type.VPORTAL))throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.query("sources",new String[]{"type","name","enabled","protected_config"},"id=?",new String[]{expected.id},null,null,null)){
                if(!c.moveToFirst()||!expected.type.name().equals(c.getString(0))||!expected.name.equals(c.getString(1))||
                    expected.enabled!=(c.getInt(2)!=0))throw new SourceException(SourceException.Kind.CANCELLED);
                SourceConfiguration current=c.isNull(3)?null:records.configuration(expected.id,expected.type,c.getString(1),c.getBlob(3));
                if(!(old==null&&current==null)&&!SourceService.sameConnection(old,current))
                    throw new SourceException(SourceException.Kind.CANCELLED);
            }
            requireExistingKey(db);saveConfig(db,next);
            ContentValues row=new ContentValues();row.put("name",next.source.name);
            if(!SourceService.sameConnection(old,next)){
                DvrService.invalidateSource(db,expected.id,app.lunatv.player.model.DvrJob.State.FAILED,app.lunatv.player.model.DvrJob.Reason.SOURCE_CHANGED,true);
                row.putNull("legacy_key");
                // Do not play cached VOD URLs belonging to the former connection.
                db.delete("vod_items","source=?",new String[]{expected.id});
                db.delete("vod_categories","source=?",new String[]{expected.id});
                db.delete("archive_progress","source=?",new String[]{expected.id});
            }
            db.update("sources",row,"id=?",new String[]{expected.id});
            if(next.source.type!=IptvSource.Type.VPORTAL)replaceRows(db,expected.id,playlist.channels,true);saveEpg(db,expected.id,playlist.epgUrls);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();dvrChanged.run();}
    }
    public void register(IptvSource source){register(SourceConfiguration.defaults(source));}
    public void register(SourceConfiguration config){
        IptvSource source=config.source;SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            requireExistingKey(db);
            insertSource(db,config);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    /** Consistent logical snapshot; never copies SQLite pages or device-bound ciphertext. */
    List<SourceConfiguration> backupConfigurations(){SQLiteDatabase db=getReadableDatabase();db.beginTransaction();try{List<SourceConfiguration> out=new ArrayList<>();try(Cursor rows=db.rawQuery("SELECT id FROM sources ORDER BY rowid LIMIT 101",null)){while(rows.moveToNext()){if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();if(out.size()>=SourceBackupService.MAX_SOURCES)throw new IllegalArgumentException();SourceConfiguration config=configuration(rows.getString(0));if(config==null)throw new SecretStorageException();out.add(config);}}db.setTransactionSuccessful();return out;}finally{db.endTransaction();}}
    private static boolean sourcePresent(SQLiteDatabase db,String id){try(Cursor row=db.rawQuery("SELECT 1 FROM sources WHERE id=?",new String[]{id})){return row.moveToFirst();}}
    int backupConflicts(List<SourceConfiguration> sources){SQLiteDatabase db=getReadableDatabase();int conflicts=0;for(SourceConfiguration source:sources)if(sourcePresent(db,source.source.id))conflicts++;return conflicts;}
    /** Add missing identities atomically, disabled and without catalogue/network/scheduler work. */
    int[] restoreMissingSources(List<SourceConfiguration> sources){SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{requireExistingKey(db);int added=0,skipped=0;for(SourceConfiguration config:sources){if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();if(sourcePresent(db,config.source.id)){skipped++;continue;}insertSource(db,config);ContentValues disabled=new ContentValues();disabled.put("enabled",0);db.update("sources",disabled,"id=?",new String[]{config.source.id});added++;}if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();db.setTransactionSuccessful();return new int[]{added,skipped};}finally{db.endTransaction();}}
    public SourceConfiguration configuration(String id){
        try(Cursor c=getReadableDatabase().query("sources",new String[]{"type","name","protected_config"},"id=?",new String[]{id},null,null,null)){
            if(!c.moveToFirst())throw new IllegalArgumentException("Unknown source");
            if(c.isNull(2))return null; // v3 source whose original endpoint was not retained.
            return records.configuration(id,IptvSource.Type.valueOf(c.getString(0)),c.getString(1),c.getBlob(2));
        }
    }
    public void updateConfiguration(SourceConfiguration config){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{requireExistingKey(db);SourceConfiguration old=configuration(config.source.id);saveConfig(db,config);
            if(!SourceService.sameConnection(old,config))DvrService.invalidateSource(db,config.source.id,app.lunatv.player.model.DvrJob.State.FAILED,app.lunatv.player.model.DvrJob.Reason.SOURCE_CHANGED,true);
            db.setTransactionSuccessful();}
        finally{db.endTransaction();dvrChanged.run();}
    }
    public List<String> epgUrls(String id){
        try(Cursor c=getReadableDatabase().query("sources",new String[]{"protected_epg"},"id=?",new String[]{id},null,null,null)){
            if(!c.moveToFirst())throw new IllegalArgumentException("Unknown source");
            return records.epg(id,c.isNull(0)?null:c.getBlob(0));
        }
    }
    public List<StoredSource> sources(){
        List<StoredSource> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,type,name,enabled,updated_at FROM sources ORDER BY rowid",null)){
            while(c.moveToNext())out.add(new StoredSource(c.getString(0),IptvSource.Type.valueOf(c.getString(1)),c.getString(2),c.getInt(3)!=0,c.getLong(4)));
        }
        return out;
    }
    public void setSourceEnabled(String id,boolean enabled){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            ContentValues row=new ContentValues();row.put("enabled",enabled?1:0);db.update("sources",row,"id=?",new String[]{id});
            if(!enabled)DvrService.invalidateSource(db,id,app.lunatv.player.model.DvrJob.State.CANCELLED,app.lunatv.player.model.DvrJob.Reason.SOURCE_UNAVAILABLE,false);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();dvrChanged.run();}
    }
    public void renameSource(String id,String name){
        ContentValues row=new ContentValues();row.put("name",name);
        getWritableDatabase().update("sources",row,"id=?",new String[]{id});
    }
    public void deleteSource(String id){SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
        DvrService.invalidateSource(db,id,app.lunatv.player.model.DvrJob.State.CANCELLED,app.lunatv.player.model.DvrJob.Reason.SOURCE_UNAVAILABLE,true);
        db.delete("sources","id=?",new String[]{id});db.setTransactionSuccessful();
    }finally{db.endTransaction();dvrChanged.run();}}
    /** Only call after a successful complete fetch. Source must already exist and match type. */
    public void replace(IptvSource source,Playlist playlist){
        if(source==null||playlist==null||playlist.channels.isEmpty())throw new IllegalArgumentException("Empty import");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.query("sources",new String[]{"type"},"id=?",new String[]{source.id},null,null,null)){
                if(!c.moveToFirst()||!source.type.name().equals(c.getString(0)))throw new IllegalArgumentException("Unknown source");
            }
            requireExistingKey(db);
            replaceRows(db,source.id,playlist.channels,true);
            saveEpg(db,source.id,playlist.epgUrls);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();dvrChanged.run();}
    }
    private static void clearSensitive(ContentValues row){
        row.put("url","");row.put("logo","");row.put("catchup_source","");row.put("headers","{}");row.put("attributes","{}");
    }
    private void replaceRows(SQLiteDatabase db,String id,List<Channel> channels,boolean protect){replaceRows(db,id,channels,protect,false);}
    private void replaceRows(SQLiteDatabase db,String id,List<Channel> channels,boolean protect,boolean merge){
        Map<String,Channel> assigned=ChannelIdentity.assign(channels);
        if(assigned.isEmpty())throw new IllegalArgumentException("Empty import");
        if(!merge)db.execSQL("UPDATE channels SET seen=0 WHERE source=?",new Object[]{id});
        int order=0;
        if(merge)try(Cursor c=db.rawQuery("SELECT COALESCE(MAX(provider_order),-1)+1 FROM channels WHERE source=?",new String[]{id})){if(c.moveToFirst())order=c.getInt(0);}
        for(Map.Entry<String,Channel> entry:assigned.entrySet()){
            Channel c=entry.getValue();
            ContentValues row=new ContentValues();
            row.put("name",c.name);row.put("url",c.url);row.put("group_name",c.group);
            row.put("tvg_id",c.tvgId);row.put("logo",c.logo);row.put("provider_id",c.providerId);
            row.put("channel_number",c.number);row.put("catchup",c.catchup);row.put("catchup_source",c.catchupSource);
            row.put("catchup_days",c.catchupDays);row.put("headers",new JSONObject(c.headers).toString());
            row.put("attributes",new JSONObject(c.attributes).toString());row.put("provider_order",order++);row.put("seen",1);
            if(protect){row.put("protected_payload",records.channel(id,entry.getKey(),c));clearSensitive(row);}
            int providerOrder=row.getAsInteger("provider_order");if(merge)row.remove("provider_order");
            if(db.update("channels",row,"source=? AND channel_key=?",new String[]{id,entry.getKey()})==0){
                row.put("provider_order",providerOrder);row.put("source",id);row.put("channel_key",entry.getKey());db.insertOrThrow("channels",null,row);
            }
        }
        if(!merge)db.delete("channels","source=? AND seen=0",new String[]{id});
        ContentValues stamp=new ContentValues();stamp.put("updated_at",System.currentTimeMillis());
        db.update("sources",stamp,"id=?",new String[]{id});
    }
    /** Update only the favorite flag; do not overwrite concurrent name/group/sort changes. */
    public void setFavorite(String sourceId,String key,boolean favorite){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.rawQuery("SELECT 1 FROM channels c JOIN sources s ON s.id=c.source WHERE c.source=? AND c.channel_key=? AND s.enabled=1",new String[]{sourceId,key})){
                if(!c.moveToFirst())throw new IllegalArgumentException("Unknown active channel");
            }
            ContentValues identity=new ContentValues();identity.put("source",sourceId);identity.put("channel_key",key);
            db.insertWithOnConflict("channel_preferences",null,identity,SQLiteDatabase.CONFLICT_IGNORE);
            ContentValues flag=new ContentValues();flag.put("favorite",favorite?1:0);
            if(db.update("channel_preferences",flag,"source=? AND channel_key=?",new String[]{sourceId,key})!=1)
                throw new IllegalStateException("Favorite update failed");
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    private void updateChannelFields(String source,String key,ContentValues fields){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.rawQuery("SELECT 1 FROM channels WHERE source=? AND channel_key=?",new String[]{source,key})){
                if(!c.moveToFirst())throw new IllegalArgumentException("Unknown channel");
            }
            writePreferenceFields(db,source,key,fields);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    private static void writePreferenceFields(SQLiteDatabase db,String source,String key,ContentValues fields){
        ContentValues identity=new ContentValues();identity.put("source",source);identity.put("channel_key",key);
        db.insertWithOnConflict("channel_preferences",null,identity,SQLiteDatabase.CONFLICT_IGNORE);
        if(db.update("channel_preferences",fields,"source=? AND channel_key=?",new String[]{source,key})!=1)
            throw new IllegalStateException("Channel preference update failed");
    }
    public void renameChannel(String source,String key,String name){
        ContentValues fields=new ContentValues();
        if(name==null)fields.putNull("custom_name");else{
            name=name.trim();if(name.isEmpty()||name.length()>200)throw new IllegalArgumentException("Invalid channel name");
            fields.put("custom_name",name);
        }
        updateChannelFields(source,key,fields);
    }
    public void groupChannel(String source,String key,String group){
        ContentValues fields=new ContentValues();
        if(group==null)fields.putNull("custom_group");else{
            group=group.trim();if(group.length()>200)throw new IllegalArgumentException("Invalid group name");
            fields.put("custom_group",group);
        }
        updateChannelFields(source,key,fields);
    }
    public void hideChannel(String source,String key,boolean hidden){
        ContentValues fields=new ContentValues();fields.put("hidden",hidden?1:0);updateChannelFields(source,key,fields);dvrChanged.run();
    }
    public void moveChannel(String source,String key,int direction){
        if(direction!=-1&&direction!=1)throw new IllegalArgumentException("Invalid move");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            List<String> keys=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT c.channel_key FROM channels c LEFT JOIN channel_preferences p ON p.source=c.source AND p.channel_key=c.channel_key WHERE c.source=? ORDER BY COALESCE(p.sort_order,c.provider_order),c.provider_order,c.id",new String[]{source})){
                while(c.moveToNext())keys.add(c.getString(0));
            }
            int index=keys.indexOf(key);if(index<0)throw new IllegalArgumentException("Unknown channel");
            int next=index+direction;
            if(next>=0&&next<keys.size()){
                Collections.swap(keys,index,next);
                for(int i=0;i<keys.size();i++){
                    ContentValues order=new ContentValues();order.put("sort_order",i);
                    writePreferenceFields(db,source,keys.get(i),order);
                }
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    public void resetChannelOrder(String source){
        ContentValues fields=new ContentValues();fields.putNull("sort_order");
        getWritableDatabase().update("channel_preferences",fields,"source=?",new String[]{source});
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
        }finally{db.endTransaction();dvrChanged.run();}
    }
    public List<StoredChannel> channels(String sourceId,boolean includeHidden,boolean favoritesOnly){return channels(sourceId,null,includeHidden,favoritesOnly,false);}
    public StoredChannel enabledChannel(String sourceId,String key){
        List<StoredChannel> result=channels(sourceId,key,false,false,true);return result.isEmpty()?null:result.get(0);
    }
    private List<StoredChannel> channels(String sourceId,String key,boolean includeHidden,boolean favoritesOnly,boolean enabledOnly){
        return channels(sourceId,key,includeHidden,favoritesOnly,enabledOnly,null);
    }
    public List<StoredChannel> channelPage(int limit,int offset){if(limit<1||limit>100||offset<0)throw new IllegalArgumentException();return channels(null,null,false,false,true," LIMIT "+limit+" OFFSET "+offset);}
    private List<StoredChannel> channels(String sourceId,String key,boolean includeHidden,boolean favoritesOnly,boolean enabledOnly,String page){
        if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
        String sql="SELECT c.id,c.source,c.channel_key,c.name,c.group_name,c.tvg_id,c.provider_id,c.channel_number,c.catchup,c.catchup_days,p.favorite,p.hidden,p.custom_name,p.custom_group,p.sort_order,c.protected_payload,s.type FROM channels c JOIN sources s ON s.id=c.source LEFT JOIN channel_preferences p ON p.source=c.source AND p.channel_key=c.channel_key WHERE 1=1";
        List<String> args=new ArrayList<>();
        if(sourceId!=null){sql+=" AND c.source=?";args.add(sourceId);}
        if(sourceId==null||enabledOnly)sql+=" AND s.enabled=1";
        if(key!=null){sql+=" AND c.channel_key=?";args.add(key);}
        if(!includeHidden)sql+=" AND COALESCE(p.hidden,0)=0";
        if(favoritesOnly)sql+=" AND p.favorite=1";
        sql+=" ORDER BY s.rowid,COALESCE(p.sort_order,c.provider_order),c.provider_order,c.id";
        if(page!=null)sql+=page;
        List<StoredChannel> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery(sql,args.toArray(new String[0]));SecretCipher.Reader reader=cipher.reader()){
            while(c.moveToNext()){
                if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
                ChannelPreferences prefs=new ChannelPreferences(c.getInt(10)!=0,c.getInt(11)!=0,c.getString(12),c.getString(13),c.isNull(14)?null:c.getInt(14));
                String id=c.getString(1),channelKey=c.getString(2);byte[] payload=c.getBlob(15);
                Channel channel=records.channel(id,channelKey,c.getString(3),c.getString(4),c.getString(5),c.getString(6),c.getString(7),c.getString(8),c.getInt(9),payload,reader);
                out.add(new StoredChannel(c.getLong(0),id,channelKey,channel,prefs,IptvSource.Type.valueOf(c.getString(16)),true,ChannelLogoRef.revision(payload)));
            }
        }
        return out;
    }
    /** Navigation metadata only: no envelope decryption and no stream credentials. */
    public List<StoredChannel> navigationChannels(){
        if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
        String sql="SELECT c.id,c.source,c.channel_key,c.name,c.group_name,c.tvg_id,c.provider_id,c.channel_number,c.catchup,c.catchup_days,p.favorite,p.hidden,p.custom_name,p.custom_group,p.sort_order,hex(substr(c.protected_payload,1,13)),s.type FROM channels c JOIN sources s ON s.id=c.source LEFT JOIN channel_preferences p ON p.source=c.source AND p.channel_key=c.channel_key WHERE s.enabled=1 AND COALESCE(p.hidden,0)=0 ORDER BY s.rowid,COALESCE(p.sort_order,c.provider_order),c.provider_order,c.id";
        List<StoredChannel> out=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery(sql,null)){
            while(c.moveToNext()){
                if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
                String source=c.getString(1),key=c.getString(2),revision=c.getString(15);
                Channel visible=new Channel(c.getString(3),"",c.getString(4),c.getString(5),ChannelLogoRef.create(source,key,revision),c.getString(6),c.getString(7),c.getString(8),"",c.getInt(9),Collections.emptyMap(),Collections.emptyMap());
                ChannelPreferences prefs=new ChannelPreferences(c.getInt(10)!=0,c.getInt(11)!=0,c.getString(12),c.getString(13),c.isNull(14)?null:c.getInt(14));
                out.add(new StoredChannel(c.getLong(0),source,key,visible,prefs,IptvSource.Type.valueOf(c.getString(16)),false,revision));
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
