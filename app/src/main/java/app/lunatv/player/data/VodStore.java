package app.lunatv.player.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.MediaEntry;
import app.lunatv.player.model.ProviderCategory;
import app.lunatv.player.model.StoredMedia;
import app.lunatv.player.model.SourceConfiguration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.json.JSONObject;
import org.json.JSONException;

/** Source-scoped VOD repository sharing ChannelDb's transaction and encryption key. */
public final class VodStore {
    private final ChannelDb owner;
    private final SecretCipher cipher;
    VodStore(ChannelDb owner,SecretCipher cipher){this.owner=owner;this.cipher=cipher;}
    static void create(SQLiteDatabase db){
        db.execSQL("CREATE TABLE vod_categories (source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, kind TEXT NOT NULL, category_id TEXT NOT NULL, name TEXT NOT NULL, parent_id TEXT NOT NULL, provider_order INTEGER NOT NULL, PRIMARY KEY(source,kind,category_id))");
        db.execSQL("CREATE TABLE vod_items (source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, kind TEXT NOT NULL, parent_id TEXT NOT NULL, media_id TEXT NOT NULL, name TEXT NOT NULL, search_name TEXT NOT NULL, category_id TEXT NOT NULL, plot TEXT NOT NULL, extension TEXT NOT NULL, season INTEGER NOT NULL, episode INTEGER NOT NULL, provider_order INTEGER NOT NULL, payload BLOB NOT NULL, PRIMARY KEY(source,kind,parent_id,media_id))");
        db.execSQL("CREATE INDEX vod_category ON vod_items(source,kind,category_id,provider_order)");
        db.execSQL("CREATE INDEX vod_name ON vod_items(source,kind,search_name)");
        db.execSQL("CREATE INDEX vod_episode ON vod_items(source,kind,parent_id,season,episode)");
        db.execSQL("CREATE TABLE vod_preferences (source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, kind TEXT NOT NULL, parent_id TEXT NOT NULL, media_id TEXT NOT NULL, favorite INTEGER NOT NULL DEFAULT 0, completed INTEGER NOT NULL DEFAULT 0, position_ms INTEGER NOT NULL DEFAULT 0, duration_ms INTEGER NOT NULL DEFAULT 0, last_viewed INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(source,kind,parent_id,media_id))");
        db.execSQL("CREATE INDEX vod_history ON vod_preferences(source,last_viewed)");
        db.execSQL("CREATE INDEX vod_favorite ON vod_preferences(source,favorite)");
    }
    private static void sourceExists(SQLiteDatabase db,String id){
        try(Cursor c=db.query("sources",new String[]{"id"},"id=?",new String[]{id},null,null,null)){
            if(!c.moveToFirst())throw new IllegalArgumentException("Unknown source");
        }
    }
    private static String value(String v){return v==null?"":v;}
    private static boolean blank(String s){return s==null||s.trim().isEmpty();}
    private static String scope(String source,MediaEntry.Kind kind,String parent,String id){
        return SecretCipher.scope("vod:"+kind.name(),source,parent.length()+":"+parent+id);
    }
    private byte[] seal(String source,MediaEntry e,String parent){
        try{
            JSONObject o=new JSONObject();o.put("url",value(e.url));o.put("poster",value(e.poster));o.put("command",value(e.command));o.put("headers",new JSONObject(e.headers));o.put("metadata",new JSONObject(e.metadata));
            return cipher.seal(scope(source,e.kind,parent,e.id),o.toString());
        }catch(JSONException ex){throw new SecretStorageException();}
    }
    private static String[] keys(String source,MediaEntry.Kind kind,String parent,String id){return new String[]{source,kind.name(),parent,id};}
    private static final String KEY_WHERE="source=? AND kind=? AND parent_id=? AND media_id=?";
    private static void rootKind(MediaEntry.Kind kind){
        if(kind!=MediaEntry.Kind.MOVIE&&kind!=MediaEntry.Kind.SERIES)throw new IllegalArgumentException("Expected movie or series catalogue");
    }
    /** Replace one complete provider catalogue; empty input is rejected to protect cached data. */
    public void replaceCatalogue(String source,MediaEntry.Kind kind,List<ProviderCategory> categories,List<MediaEntry> entries){
        rootKind(kind);replace(source,kind,"",categories,entries);
    }
    /** Replace episodes for a single series, leaving other series and preferences intact. */
    public void replaceEpisodes(String source,String seriesId,List<MediaEntry> entries){
        if(blank(seriesId))throw new IllegalArgumentException("Missing series");
        replace(source,MediaEntry.Kind.EPISODE,seriesId,null,entries);
    }
    /** Hold the database transaction across connection validation and catalogue replacement.
     * A stale network response must not recreate content after connection edit or disable.
     */
    void replaceVerified(SourceConfiguration expected,MediaEntry.Kind kind,String parent,List<ProviderCategory> categories,List<MediaEntry> entries)throws SourceException{replaceVerified(expected,kind,parent,categories,entries,false);}
    void replaceVerified(SourceConfiguration expected,MediaEntry.Kind kind,String parent,List<ProviderCategory> categories,List<MediaEntry> entries,boolean merge)throws SourceException{
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            String source=expected.source.id;
            try(Cursor c=db.rawQuery("SELECT enabled FROM sources WHERE id=?",new String[]{source})){
                if(!c.moveToFirst()||c.getInt(0)==0)throw new SourceException(SourceException.Kind.CANCELLED);
            }
            if(!SourceService.sameConnection(expected,owner.configuration(source))||Thread.currentThread().isInterrupted())
                throw new SourceException(SourceException.Kind.CANCELLED);
            if(merge){rootKind(kind);replace(source,kind,parent,categories,entries,null,true);}
            else if(kind==MediaEntry.Kind.EPISODE)replaceEpisodes(source,parent,entries);
            else replaceCatalogue(source,kind,categories,entries);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    static final class Snapshot {
        final SourceConfiguration expected;final MediaEntry.Kind kind;final String scope,parent,seriesCommand;
        final java.util.Map<String,byte[]> versions=new java.util.LinkedHashMap<>();
        Snapshot(SourceConfiguration expected,MediaEntry.Kind kind,String scope,StoredMedia series){this.expected=expected;this.kind=kind;this.scope=scope;parent=series==null?"":series.entry.id;seriesCommand=series==null?null:series.entry.command;}
    }
    private static byte[] fingerprint(byte[] payload){
        try{return java.security.MessageDigest.getInstance("SHA-256").digest(payload);}catch(java.security.NoSuchAlgorithmException ex){throw new AssertionError(ex);}
    }
    Snapshot snapshot(SourceConfiguration expected,MediaEntry.Kind kind,String scope,StoredMedia series)throws SourceException{
        Snapshot snapshot=new Snapshot(expected,kind,scope,series);
        String sql="SELECT media_id,payload FROM vod_items WHERE source=? AND kind=? AND parent_id=?";
        List<String> args=new ArrayList<>();Collections.addAll(args,expected.source.id,kind.name(),snapshot.parent);
        if(series==null){
            sql+=" AND category_id IN (WITH RECURSIVE tree(id) AS (SELECT ? UNION SELECT c.category_id FROM vod_categories c JOIN tree t ON c.parent_id=t.id WHERE c.source=? AND c.kind=?) SELECT id FROM tree)";
            Collections.addAll(args,scope,expected.source.id,kind.name());
        }
        try(Cursor c=owner.getReadableDatabase().rawQuery(sql,args.toArray(new String[0]))){
            while(c.moveToNext()){
                if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
                if(snapshot.versions.size()>=100000)throw new SourceException(SourceException.Kind.TOO_LARGE);
                snapshot.versions.put(c.getString(0),fingerprint(c.getBlob(1)));
            }
        }
        return snapshot;
    }
    /** Called only once the cursor has validated every page. Preferences remain for returning provider IDs. */
    int finishVerified(Snapshot snapshot,Set<String> seen)throws SourceException{
        if(seen.isEmpty())return 0;
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();int deleted=0;
        try{
            String source=snapshot.expected.source.id;
            try(Cursor c=db.rawQuery("SELECT enabled FROM sources WHERE id=?",new String[]{source})){
                if(!c.moveToFirst()||c.getInt(0)==0)throw new SourceException(SourceException.Kind.CANCELLED);
            }
            if(!SourceService.sameConnection(snapshot.expected,owner.configuration(source)))throw new SourceException(SourceException.Kind.CANCELLED);
            if(snapshot.seriesCommand!=null){StoredMedia series=item(source,MediaEntry.Kind.SERIES,"",snapshot.parent);if(series==null||!snapshot.seriesCommand.equals(series.entry.command))throw new SourceException(SourceException.Kind.CANCELLED);}
            for(java.util.Map.Entry<String,byte[]> entry:snapshot.versions.entrySet()){
                if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
                if(seen.contains(entry.getKey()))continue;
                String[] keys=keys(source,snapshot.kind,snapshot.parent,entry.getKey());
                try(Cursor c=db.query("vod_items",new String[]{"payload"},KEY_WHERE,keys,null,null,null)){
                    if(!c.moveToFirst()||!java.util.Arrays.equals(entry.getValue(),fingerprint(c.getBlob(0))))continue;
                }
                deleted+=db.delete("vod_items",KEY_WHERE,keys);
                if(snapshot.kind==MediaEntry.Kind.SERIES)db.delete("vod_items","source=? AND kind='EPISODE' AND parent_id=?",new String[]{source,entry.getKey()});
            }
            db.setTransactionSuccessful();return deleted;
        }finally{db.endTransaction();}
    }
    void mergeEpisodesVerified(SourceConfiguration expected,StoredMedia series,List<MediaEntry> entries)throws SourceException{
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.rawQuery("SELECT enabled FROM sources WHERE id=?",new String[]{expected.source.id})){
                if(!c.moveToFirst()||c.getInt(0)==0)throw new SourceException(SourceException.Kind.CANCELLED);
            }
            StoredMedia current=item(expected.source.id,MediaEntry.Kind.SERIES,"",series.entry.id);
            if(!expected.source.id.equals(series.sourceId)||!SourceService.sameConnection(expected,owner.configuration(expected.source.id))||Thread.currentThread().isInterrupted()||current==null||!current.entry.command.equals(series.entry.command))throw new SourceException(SourceException.Kind.CANCELLED);
            replace(expected.source.id,MediaEntry.Kind.EPISODE,series.entry.id,null,entries,series.entry.id,true);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    void replaceSectionVerified(SourceConfiguration expected,MediaEntry.Kind kind,String section,List<ProviderCategory> categories,List<MediaEntry> entries)throws SourceException{
        mergeSectionVerified(expected,kind,section,categories,entries,false);
    }
    void mergeSectionVerified(SourceConfiguration expected,MediaEntry.Kind kind,String section,List<ProviderCategory> categories,List<MediaEntry> entries,boolean merge)throws SourceException{
        if(blank(section))throw new IllegalArgumentException("Missing section");
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.rawQuery("SELECT enabled FROM sources WHERE id=?",new String[]{expected.source.id})){
                if(!c.moveToFirst()||c.getInt(0)==0)throw new SourceException(SourceException.Kind.CANCELLED);
            }
            if(!SourceService.sameConnection(expected,owner.configuration(expected.source.id))||Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
            replace(expected.source.id,kind,"",categories,entries,section,merge);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    private void replace(String source,MediaEntry.Kind kind,String parent,List<ProviderCategory> categories,List<MediaEntry> entries){replace(source,kind,parent,categories,entries,null);}
    private void replace(String source,MediaEntry.Kind kind,String parent,List<ProviderCategory> categories,List<MediaEntry> entries,String section){replace(source,kind,parent,categories,entries,section,false);}
    private void replace(String source,MediaEntry.Kind kind,String parent,List<ProviderCategory> categories,List<MediaEntry> entries,String section,boolean merge){
        if(blank(source)||entries==null||(!merge&&entries.isEmpty()))throw new IllegalArgumentException("Empty VOD update");
        if(kind!=MediaEntry.Kind.EPISODE&&categories==null)throw new IllegalArgumentException("Missing categories");
        Set<String> ids=new HashSet<>();
        for(MediaEntry e:entries){
            if(e==null||e.kind!=kind||blank(e.id)||blank(e.name)||!ids.add(e.id)||
                (kind==MediaEntry.Kind.EPISODE&&!parent.equals(e.seriesId))||e.season<0||e.episode<0)
                throw new IllegalArgumentException("Invalid VOD catalogue");
        }
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            sourceExists(db,source);owner.requireExistingKey(db);
            if(kind==MediaEntry.Kind.EPISODE){
                try(Cursor c=db.query("vod_items",new String[]{"media_id"},KEY_WHERE,keys(source,MediaEntry.Kind.SERIES,"",parent),null,null,null)){
                    if(!c.moveToFirst())throw new IllegalArgumentException("Unknown series");
                }
            }
            if(section!=null&&!merge){
                String subtree="WITH RECURSIVE tree(id) AS (SELECT ? UNION SELECT c.category_id FROM vod_categories c JOIN tree t ON c.parent_id=t.id WHERE c.source=? AND c.kind=?) SELECT id FROM tree";
                Object[] args={source,kind.name(),section,source,kind.name()};
                db.execSQL("DELETE FROM vod_items WHERE source=? AND kind=? AND category_id IN ("+subtree+")",args);
                db.execSQL("DELETE FROM vod_categories WHERE source=? AND kind=? AND category_id IN ("+subtree+")",args);
            }
            if(categories!=null){
                if(section==null&&!merge)db.delete("vod_categories","source=? AND kind=?",new String[]{source,kind.name()});
                Set<String> catIds=new HashSet<>();int order=0;
                for(ProviderCategory c:categories){
                    if(c==null||blank(c.id)||blank(c.name)||!catIds.add(c.id))throw new IllegalArgumentException("Invalid VOD categories");
                    ContentValues row=new ContentValues();row.put("source",source);row.put("kind",kind.name());
                    row.put("category_id",c.id);row.put("name",c.name);row.put("parent_id",value(c.parentId));row.put("provider_order",order++);
                    if(merge){if(db.insertWithOnConflict("vod_categories",null,row,SQLiteDatabase.CONFLICT_REPLACE)<0)throw new IllegalStateException("Cannot save category");}else db.insertOrThrow("vod_categories",null,row);
                }
            }
            if(section==null&&!merge)db.delete("vod_items","source=? AND kind=? AND parent_id=?",new String[]{source,kind.name(),parent});
            int order=0;
            for(MediaEntry e:entries){
                ContentValues row=new ContentValues();row.put("source",source);row.put("kind",kind.name());
                row.put("parent_id",parent);row.put("media_id",e.id);row.put("name",e.name);
                row.put("search_name",e.name.toLowerCase(Locale.ROOT));row.put("category_id",value(e.categoryId));
                row.put("plot",value(e.plot));row.put("extension",value(e.extension));row.put("season",e.season);
                row.put("episode",e.episode);row.put("provider_order",order++);row.put("payload",seal(source,e,parent));
                if(merge){if(db.insertWithOnConflict("vod_items",null,row,SQLiteDatabase.CONFLICT_REPLACE)<0)throw new IllegalStateException("Cannot save item");}else db.insertOrThrow("vod_items",null,row);
            }
            if(kind==MediaEntry.Kind.SERIES&&!merge){
                db.execSQL("DELETE FROM vod_items WHERE source=? AND kind='EPISODE' AND NOT EXISTS (SELECT 1 FROM vod_items s WHERE s.source=vod_items.source AND s.kind='SERIES' AND s.parent_id='' AND s.media_id=vod_items.parent_id)",new Object[]{source});
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    public List<ProviderCategory> categories(String source,MediaEntry.Kind kind){
        rootKind(kind);List<ProviderCategory> result=new ArrayList<>();
        try(Cursor c=owner.getReadableDatabase().rawQuery("SELECT category_id,name,parent_id FROM vod_categories WHERE source=? AND kind=? ORDER BY provider_order",new String[]{source,kind.name()})){
            while(c.moveToNext())result.add(new ProviderCategory(c.getString(0),c.getString(1),c.getString(2)));
        }
        return Collections.unmodifiableList(result);
    }
    /** Paged prefix search, category filter, favorites and viewing history. Disabled sources are excluded. */
    public List<StoredMedia> list(String source,MediaEntry.Kind kind,String parent,String category,String search,boolean favorites,boolean history,int limit,int offset){
        Objects.requireNonNull(kind);
        if(limit<1||limit>500||offset<0)throw new IllegalArgumentException("Invalid page");
        if(kind==MediaEntry.Kind.EPISODE&&blank(parent))throw new IllegalArgumentException("Missing series");
        if(kind!=MediaEntry.Kind.EPISODE&&!blank(parent))throw new IllegalArgumentException("Unexpected series");
        return query(source,kind,parent,category,search,favorites,history,limit,offset,null,null);
    }
    public StoredMedia item(String source,MediaEntry.Kind kind,String parent,String id){
        if(blank(source)||blank(id)||kind==null||(kind==MediaEntry.Kind.EPISODE&&blank(parent))||(kind!=MediaEntry.Kind.EPISODE&&!blank(parent)))
            throw new IllegalArgumentException("Invalid media identity");
        List<StoredMedia> result=query(source,kind,parent,null,null,false,false,1,0,id,null);
        return result.isEmpty()?null:result.get(0);
    }
    public List<Integer> seasons(String source,String parent){
        if(blank(source)||blank(parent))throw new IllegalArgumentException("Missing series");
        List<Integer> result=new ArrayList<>();
        try(Cursor c=owner.getReadableDatabase().rawQuery("SELECT DISTINCT v.season FROM vod_items v JOIN sources s ON s.id=v.source WHERE s.enabled=1 AND v.source=? AND v.kind='EPISODE' AND v.parent_id=? ORDER BY v.season",new String[]{source,parent})){
            while(c.moveToNext())result.add(c.getInt(0));
        }
        return Collections.unmodifiableList(result);
    }
    public List<StoredMedia> episodes(String source,String parent,Integer season,String search,boolean favorites,boolean history,int limit,int offset){
        if(blank(source)||blank(parent)||limit<1||limit>500||offset<0||(season!=null&&season<0))throw new IllegalArgumentException("Invalid episode page");
        return query(source,MediaEntry.Kind.EPISODE,parent,null,search,favorites,history,limit,offset,null,season);
    }
    private List<StoredMedia> query(String source,MediaEntry.Kind kind,String parent,String category,String search,boolean favorites,boolean history,int limit,int offset,String idFilter,Integer season){
        String sql="SELECT v.source,v.kind,v.parent_id,v.media_id,v.name,v.category_id,v.plot,v.extension,v.season,v.episode,v.payload,p.favorite,p.completed,p.position_ms,p.duration_ms,p.last_viewed FROM vod_items v JOIN sources s ON s.id=v.source LEFT JOIN vod_preferences p ON p.source=v.source AND p.kind=v.kind AND p.parent_id=v.parent_id AND p.media_id=v.media_id WHERE s.enabled=1 AND v.kind=? AND v.parent_id=?";
        List<String> args=new ArrayList<>();args.add(kind.name());args.add(value(parent));
        if(source!=null){sql+=" AND v.source=?";args.add(source);}
        if(category!=null){
            sql+=" AND v.category_id IN (WITH RECURSIVE descendants(id) AS (SELECT ? UNION SELECT c.category_id FROM vod_categories c JOIN descendants d ON c.parent_id=d.id WHERE c.source=v.source AND c.kind=v.kind) SELECT id FROM descendants)";args.add(category);
        }
        if(idFilter!=null){sql+=" AND v.media_id=?";args.add(idFilter);}
        if(season!=null){sql+=" AND v.season=?";args.add(Integer.toString(season));}
        if(!blank(search)){sql+=" AND v.search_name LIKE ? ESCAPE '!'";args.add(search.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");}
        if(favorites)sql+=" AND p.favorite=1";
        if(history)sql+=" AND p.last_viewed>0";
        sql+=" ORDER BY "+(history?"p.last_viewed DESC,":"")+"s.rowid,"+(kind==MediaEntry.Kind.EPISODE?"v.season,v.episode,":"")+"v.provider_order,v.media_id LIMIT ? OFFSET ?";
        args.add(Integer.toString(limit));args.add(Integer.toString(offset));
        List<StoredMedia> result=new ArrayList<>();
        try(Cursor c=owner.getReadableDatabase().rawQuery(sql,args.toArray(new String[0]))){
            while(c.moveToNext()){
                String src=c.getString(0),par=c.getString(2),id=c.getString(3);
                MediaEntry.Kind k=MediaEntry.Kind.valueOf(c.getString(1));
                try{
                    JSONObject o=new JSONObject(cipher.open(scope(src,k,par,id),c.getBlob(10)));
                    MediaEntry e=new MediaEntry(k,id,c.getString(4),c.getString(5),o.getString("poster"),c.getString(6),
                        c.getString(7),o.getString("url"),par,c.getInt(8),c.getInt(9),o.optString("command",""),readHeaders(o.optJSONObject("headers")),readHeaders(o.optJSONObject("metadata")));
                    result.add(new StoredMedia(src,e,c.getInt(11)!=0,c.getInt(12)!=0,c.getLong(13),c.getLong(14),c.getLong(15)));
                }catch(JSONException ex){throw new SecretStorageException();}
            }
        }
        return Collections.unmodifiableList(result);
    }
    public void setFavorite(String source,MediaEntry.Kind kind,String parent,String id,boolean favorite){
        ContentValues changes=new ContentValues();changes.put("favorite",favorite?1:0);
        preference(source,kind,value(parent),id,changes);
    }
    private static java.util.Map<String,String> readHeaders(JSONObject json)throws JSONException{
        java.util.Map<String,String> headers=new java.util.LinkedHashMap<>();
        if(json!=null){java.util.Iterator<String> keys=json.keys();while(keys.hasNext()){String k=keys.next();headers.put(k,json.getString(k));}}
        return headers;
    }
    public void saveProgress(String source,MediaEntry.Kind kind,String parent,String id,long positionMs,long durationMs,boolean completed,long viewedAt){
        if(kind==MediaEntry.Kind.SERIES||positionMs<0||durationMs<0||viewedAt<=0||(durationMs>0&&positionMs>durationMs))
            throw new IllegalArgumentException("Invalid playback progress");
        ContentValues changes=new ContentValues();changes.put("position_ms",positionMs);changes.put("duration_ms",durationMs);
        changes.put("completed",completed?1:0);changes.put("last_viewed",viewedAt);
        preference(source,kind,value(parent),id,changes);
    }
    private void preference(String source,MediaEntry.Kind kind,String parent,String id,ContentValues changes){
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            String[] keys=keys(source,kind,parent,id);
            try(Cursor c=db.query("vod_items",new String[]{"media_id"},KEY_WHERE,keys,null,null,null)){
                if(!c.moveToFirst())throw new IllegalArgumentException("Unknown VOD item");
            }
            ContentValues row=new ContentValues();row.put("source",source);row.put("kind",kind.name());row.put("parent_id",parent);row.put("media_id",id);
            db.insertWithOnConflict("vod_preferences",null,row,SQLiteDatabase.CONFLICT_IGNORE);
            if(db.update("vod_preferences",changes,KEY_WHERE,keys)!=1)throw new IllegalStateException("Cannot save preferences");
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
}
