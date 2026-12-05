package app.lunatv.player.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import app.lunatv.player.model.EpgChannel;
import app.lunatv.player.model.EpgProgramme;
import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.EpgMatch;
import app.lunatv.player.model.EpgFeedInfo;
import okhttp3.HttpUrl;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;

/** Independent XMLTV feeds and atomic streaming imports. Run on a worker thread. */
public final class EpgStore {
    private static final long MINUTE=60000L;
    private static final int MAX_CHANNELS=100000,MAX_PROGRAMMES=3000000;
    private final ChannelDb owner;
    private final SecretCipher cipher;
    EpgStore(ChannelDb owner,SecretCipher cipher){this.owner=owner;this.cipher=cipher;}
    static void create(SQLiteDatabase db){
        db.execSQL("CREATE TABLE epg_sources (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, endpoint BLOB NOT NULL, enabled INTEGER NOT NULL, priority INTEGER NOT NULL, shift_minutes INTEGER NOT NULL, updated_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE epg_channels (feed TEXT NOT NULL REFERENCES epg_sources(id) ON DELETE CASCADE, channel_id TEXT NOT NULL, names TEXT NOT NULL, icon BLOB, PRIMARY KEY(feed,channel_id))");
        db.execSQL("CREATE TABLE epg_names (feed TEXT NOT NULL, channel_id TEXT NOT NULL, normalized TEXT NOT NULL, PRIMARY KEY(feed,channel_id,normalized), FOREIGN KEY(feed,channel_id) REFERENCES epg_channels(feed,channel_id) ON DELETE CASCADE)");
        db.execSQL("CREATE INDEX epg_names_lookup ON epg_names(normalized,feed,channel_id)");
        db.execSQL("CREATE TABLE epg_programmes (feed TEXT NOT NULL REFERENCES epg_sources(id) ON DELETE CASCADE, channel_id TEXT NOT NULL, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, category TEXT NOT NULL, icon BLOB, PRIMARY KEY(feed,channel_id,start_ms,end_ms,title))");
        db.execSQL("CREATE INDEX epg_programmes_end ON epg_programmes(feed,channel_id,end_ms)");
        db.execSQL("CREATE TABLE epg_bindings (source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, channel_key TEXT NOT NULL, feed TEXT NOT NULL REFERENCES epg_sources(id) ON DELETE CASCADE, epg_id TEXT NOT NULL, shift_minutes INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(source,channel_key))");
        // No FK to transient catalogue rows: manual mappings survive temporary absence.
    }
    static void addOwnership(SQLiteDatabase db){
        db.execSQL("ALTER TABLE epg_sources ADD COLUMN owner_source TEXT REFERENCES sources(id) ON DELETE CASCADE");
        db.execSQL("CREATE INDEX epg_source_owner ON epg_sources(owner_source)");
    }
    private static String scope(String kind,String feed,String key){return SecretCipher.scope("epg:"+kind,feed,key);}
    private static boolean blank(String s){return s==null||s.trim().isEmpty();}
    static String normalized(String s){return s==null?"":s.trim().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);}
    private static String canonicalEndpoint(String endpoint){
        HttpUrl url=HttpUrl.parse(endpoint);
        return url==null||!url.username().isEmpty()||!url.password().isEmpty()?null:url.newBuilder().fragment(null).build().toString();
    }
    private static void validateEndpoint(String endpoint){
        if(canonicalEndpoint(endpoint)==null)throw new IllegalArgumentException("Invalid EPG endpoint");
    }
    public void register(EpgSource source){
        validateEndpoint(source.endpoint);SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            owner.requireExistingKey(db);
            ContentValues row=new ContentValues();row.put("id",source.id);row.put("name",source.name);
            row.put("endpoint",cipher.seal(scope("endpoint",source.id,""),source.endpoint));
            row.put("enabled",source.enabled?1:0);row.put("priority",source.priority);row.put("shift_minutes",source.shiftMinutes);
            db.insertOrThrow("epg_sources",null,row);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    /** Insert a validated portable feed inside the caller's restore transaction.
     * Newly restored feeds remain disabled until the user explicitly enables them.
     */
    void restoreFeed(SQLiteDatabase db,EpgSource source){
        validateEndpoint(source.endpoint);owner.requireExistingKey(db);
        ContentValues row=new ContentValues();row.put("id",source.id);row.put("name",source.name);
        row.put("endpoint",cipher.seal(scope("endpoint",source.id,""),source.endpoint));
        row.put("enabled",0);row.put("priority",source.priority);row.put("shift_minutes",source.shiftMinutes);
        if(source.ownerSource!=null)row.put("owner_source",source.ownerSource);
        db.insertOrThrow("epg_sources",null,row);
    }
    static String discoveredId(String source,String endpoint){
        String canonical=canonicalEndpoint(endpoint);
        return canonical==null?null:"discovered:"+ChannelIdentity.digest(source.length()+":"+source+canonical);
    }
    static boolean sameEndpoint(String first,String second){
        String canonical=canonicalEndpoint(first);return canonical!=null&&canonical.equals(canonicalEndpoint(second));
    }
    /** Materialize discovered feeds, independently scoped by playlist. Preserve unchanged feed settings. */
    public void reconcileDiscovered(){
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            owner.requireExistingKey(db);
            for(app.lunatv.player.model.StoredSource src:owner.sources()){
                java.util.Set<String> wanted=new java.util.LinkedHashSet<>();
                for(String endpoint:owner.epgUrls(src.id)){
                    String url=canonicalEndpoint(endpoint);
                    if(url==null)continue;
                    String id="discovered:"+ChannelIdentity.digest(src.id.length()+":"+src.id+url);
                    if(!wanted.add(id))continue;
                    try(Cursor c=db.query("epg_sources",new String[]{"id"},"id=? AND owner_source=?",new String[]{id,src.id},null,null,null)){
                        if(c.moveToFirst())continue;
                    }
                    ContentValues row=new ContentValues();row.put("id",id);row.put("name","XMLTV");
                    row.put("endpoint",cipher.seal(scope("endpoint",id,""),url));row.put("enabled",1);
                    row.put("priority",100);row.put("shift_minutes",0);row.put("owner_source",src.id);
                    db.insertOrThrow("epg_sources",null,row);
                }
                List<String> obsolete=new ArrayList<>();
                try(Cursor c=db.query("epg_sources",new String[]{"id"},"owner_source=?",new String[]{src.id},null,null,null)){
                    while(c.moveToNext())if(!wanted.contains(c.getString(0)))obsolete.add(c.getString(0));
                }
                for(String id:obsolete)db.delete("epg_sources","id=? AND owner_source=?",new String[]{id,src.id});
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    public List<EpgSource> sources(){return sources(false);}
    public List<EpgSource> activeSources(){return sources(true);}
    private List<EpgSource> sources(boolean activeOnly){
        List<EpgSource> out=new ArrayList<>();
        String sql="SELECT e.id,e.name,e.endpoint,e.enabled,e.priority,e.shift_minutes,e.updated_at,e.owner_source FROM epg_sources e LEFT JOIN sources o ON o.id=e.owner_source";
        if(activeOnly)sql+=" WHERE e.enabled=1 AND (e.owner_source IS NULL OR o.enabled=1)";
        sql+=" ORDER BY e.priority,e.id";
        try(Cursor c=owner.getReadableDatabase().rawQuery(sql,null)){
            while(c.moveToNext())out.add(new EpgSource(c.getString(0),c.getString(1),cipher.open(scope("endpoint",c.getString(0),""),c.getBlob(2)),c.getInt(3)!=0,c.getInt(4),c.getInt(5),c.getLong(6),c.getString(7)));
        }
        return Collections.unmodifiableList(out);
    }
    /** Metadata only: listing settings never decrypts or exposes endpoints. */
    public List<EpgFeedInfo> feedInfo(){
        List<EpgFeedInfo> out=new ArrayList<>();
        String sql="SELECT e.id,e.name,e.enabled,e.priority,e.shift_minutes,e.updated_at,e.owner_source,o.name,COALESCE(o.enabled,0) FROM epg_sources e LEFT JOIN sources o ON o.id=e.owner_source ORDER BY e.priority,e.id";
        try(Cursor c=owner.getReadableDatabase().rawQuery(sql,null)){
            while(c.moveToNext())out.add(new EpgFeedInfo(c.getString(0),c.getString(1),c.getInt(2)!=0,c.getInt(3),c.getInt(4),c.getLong(5),c.getString(6),c.getString(7),c.getInt(8)!=0));
        }
        return Collections.unmodifiableList(out);
    }
    public EpgSource source(String id){
        try(Cursor c=owner.getReadableDatabase().rawQuery("SELECT id,name,endpoint,enabled,priority,shift_minutes,updated_at,owner_source FROM epg_sources WHERE id=?",new String[]{id})){
            if(!c.moveToFirst())throw new IllegalArgumentException("Unknown EPG source");
            return new EpgSource(c.getString(0),c.getString(1),cipher.open(scope("endpoint",id,""),c.getBlob(2)),c.getInt(3)!=0,c.getInt(4),c.getInt(5),c.getLong(6),c.getString(7));
        }
    }
    public boolean active(String id){
        try(Cursor c=owner.getReadableDatabase().rawQuery("SELECT 1 FROM epg_sources e LEFT JOIN sources o ON o.id=e.owner_source WHERE e.id=? AND e.enabled=1 AND (e.owner_source IS NULL OR o.enabled=1)",new String[]{id})){return c.moveToFirst();}
    }
    /** Paged literal substring search; no decryption of image URLs is needed for mapping. */
    public List<EpgChannel> searchChannels(String feed,String query,int limit,int offset){
        if(limit<1||limit>100||offset<0)throw new IllegalArgumentException("Invalid EPG page");
        String q=normalized(query).replace("!","!!").replace("%","!%").replace("_","!_");
        String pattern="%"+q+"%";
        List<EpgChannel> out=new ArrayList<>();
        String sql="SELECT c.channel_id,c.names FROM epg_channels c WHERE c.feed=? AND (LOWER(c.channel_id) LIKE ? ESCAPE '!' OR EXISTS(SELECT 1 FROM epg_names n WHERE n.feed=c.feed AND n.channel_id=c.channel_id AND n.normalized LIKE ? ESCAPE '!')) ORDER BY c.channel_id LIMIT ? OFFSET ?";
        try(Cursor c=owner.getReadableDatabase().rawQuery(sql,new String[]{feed,pattern,pattern,Integer.toString(limit),Integer.toString(offset)})){
            while(c.moveToNext()){
                List<String> names=new ArrayList<>();
                try{JSONArray array=new JSONArray(c.getString(1));for(int i=0;i<array.length();i++)names.add(array.getString(i));}
                catch(JSONException ex){throw new IllegalStateException("Invalid guide channel names");}
                out.add(new EpgChannel(c.getString(0),"",names));
            }
        }
        return Collections.unmodifiableList(out);
    }
    /** Raw manual binding shift, not the combined feed and channel shift. */
    public EpgMatch manualBinding(String source,String channelKey){
        try(Cursor c=owner.getReadableDatabase().rawQuery("SELECT feed,epg_id,shift_minutes FROM epg_bindings WHERE source=? AND channel_key=?",new String[]{source,channelKey})){
            return c.moveToFirst()?new EpgMatch(c.getString(0),c.getString(1),c.getInt(2),true):null;
        }
    }
    public void configure(String id,String name,boolean enabled,int priority,int shiftMinutes){
        if(shiftMinutes < -1440||shiftMinutes > 1440||name==null)throw new IllegalArgumentException("Invalid EPG settings");
        ContentValues row=new ContentValues();row.put("name",name);row.put("enabled",enabled?1:0);
        row.put("priority",priority);row.put("shift_minutes",shiftMinutes);
        if(owner.getWritableDatabase().update("epg_sources",row,"id=?",new String[]{id})!=1)
            throw new IllegalArgumentException("Unknown EPG source");
    }
    public void delete(String id){owner.getWritableDatabase().delete("epg_sources","id=?",new String[]{id});}
    private static void exists(SQLiteDatabase db,String id){
        try(Cursor c=db.query("epg_sources",new String[]{"id"},"id=?",new String[]{id},null,null,null)){
            if(!c.moveToFirst())throw new IllegalArgumentException("Unknown EPG source");
        }
    }
    private byte[] icon(String kind,String feed,String key,String url){
        return blank(url)?null:cipher.seal(scope(kind,feed,key),url);
    }
    private String icon(String kind,String feed,String key,byte[] blob){
        return blob==null?"":cipher.open(scope(kind,feed,key),blob);
    }
    private static String programmeKey(String channel,long start,long end,String title){
        return channel.length()+":"+channel+":"+start+":"+end+":"+title;
    }
    /** Retain existing feed on malformed, empty, interrupted or oversized import.
     * Raw source timestamps are stored; shifts are applied only on query.
     * Caller owns input and selects retention window in raw UTC milliseconds.
     */
    public int replace(String feed,InputStream input,long from,long until,long updatedAt)throws IOException{
        return replaceInternal(feed,null,null,input,from,until,updatedAt);
    }
    public int replaceIfActive(EpgSource source,InputStream input,long from,long until,long updatedAt)throws IOException{
        return replaceInternal(source.id,source,null,input,from,until,updatedAt);
    }
    int replaceEdited(EpgSource expected,String endpoint,InputStream input,long from,long until,long updatedAt)throws IOException{
        if(expected==null||expected.ownerSource!=null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        validateEndpoint(endpoint);
        return replaceInternal(expected.id,expected,endpoint,input,from,until,updatedAt);
    }
    private int replaceInternal(String feed,EpgSource expected,String editedEndpoint,InputStream input,long from,long until,long updatedAt)throws IOException{
        if(input==null||from>=until||updatedAt<=0)throw new IllegalArgumentException("Invalid guide import");
        SQLiteDatabase db=owner.getWritableDatabase();
        String tag=Integer.toHexString(feed.hashCode());long importStart=System.nanoTime();
        android.util.Log.i("LunaEPG","feed="+tag+" stage=import waiting wal="+db.isWriteAheadLoggingEnabled());
        db.beginTransactionNonExclusive();
        android.util.Log.i("LunaEPG","feed="+tag+" stage=import transaction waitMs="+((System.nanoTime()-importStart)/1000000));
        try{
            owner.requireExistingKey(db);
            if(expected==null)exists(db,feed);
            if(expected!=null){
                try(Cursor c=db.rawQuery("SELECT e.endpoint,e.enabled,e.owner_source,COALESCE(o.enabled,0) FROM epg_sources e LEFT JOIN sources o ON o.id=e.owner_source WHERE e.id=?",new String[]{feed})){
                    if(!c.moveToFirst()||!expected.endpoint.equals(cipher.open(scope("endpoint",feed,""),c.getBlob(0)))||
                        (editedEndpoint==null&&(c.getInt(1)==0||(!c.isNull(2)&&c.getInt(3)==0)))||
                        (editedEndpoint!=null&&(!c.isNull(2)||expected.enabled!=(c.getInt(1)!=0))))
                        throw new SourceException(SourceException.Kind.CANCELLED);
                    if(!c.isNull(2)){
                        boolean stillWanted=false;
                        for(String url:owner.epgUrls(c.getString(2)))if(expected.endpoint.equals(canonicalEndpoint(url))){stillWanted=true;break;}
                        if(!stillWanted)throw new SourceException(SourceException.Kind.CANCELLED);
                    }
                }
            }
            db.delete("epg_programmes","feed=?",new String[]{feed});
            db.delete("epg_channels","feed=?",new String[]{feed});
            final int[] counts={0,0,0};
            final long[] lastProgress={System.nanoTime()};
            try(SQLiteStatement programme=db.compileStatement("INSERT OR REPLACE INTO epg_programmes(feed,channel_id,start_ms,end_ms,title,description,category,icon) VALUES(?,?,?,?,?,?,?,?)")){
                XmltvParser.parse(input,new XmltvParser.Sink(){
                    @Override public void channel(EpgChannel ch)throws IOException{
                        if(Thread.currentThread().isInterrupted())throw new IOException("EPG import interrupted");
                        if(++counts[0]>MAX_CHANNELS)throw new IOException("EPG channel limit");
                        ContentValues row=new ContentValues();row.put("feed",feed);row.put("channel_id",ch.id);
                        row.put("names",new JSONArray(ch.displayNames).toString());row.put("icon",icon("channel-icon",feed,ch.id,ch.icon));
                        db.insertWithOnConflict("epg_channels",null,row,SQLiteDatabase.CONFLICT_REPLACE);
                        for(String name:ch.displayNames){
                            String n=normalized(name);if(n.isEmpty())continue;
                            ContentValues alias=new ContentValues();alias.put("feed",feed);alias.put("channel_id",ch.id);alias.put("normalized",n);
                            db.insertWithOnConflict("epg_names",null,alias,SQLiteDatabase.CONFLICT_IGNORE);
                        }
                        importProgress(tag,counts,lastProgress,importStart);
                    }
                    @Override public void programme(EpgProgramme p)throws IOException{
                        if(Thread.currentThread().isInterrupted())throw new IOException("EPG import interrupted");
                        if(++counts[1]>MAX_PROGRAMMES)throw new IOException("EPG programme limit");
                        if(p.endMillis<=from||p.startMillis>=until){importProgress(tag,counts,lastProgress,importStart);return;}
                        counts[2]++;
                        programme.clearBindings();programme.bindString(1,feed);programme.bindString(2,p.channelId);
                        programme.bindLong(3,p.startMillis);programme.bindLong(4,p.endMillis);programme.bindString(5,p.title);
                        programme.bindString(6,p.description);programme.bindString(7,p.category);
                        byte[] blob=icon("programme-icon",feed,programmeKey(p.channelId,p.startMillis,p.endMillis,p.title),p.icon);
                        if(blob==null)programme.bindNull(8);else programme.bindBlob(8,blob);
                        programme.executeInsert();
                        importProgress(tag,counts,lastProgress,importStart);
                    }
                });
            }
            if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
            if(counts[2]==0)throw new IOException("Empty EPG import window");
            // Some valid feeds omit explicit channel declarations; retain those programme IDs.
            db.execSQL("INSERT OR IGNORE INTO epg_channels(feed,channel_id,names) SELECT DISTINCT feed,channel_id,'[]' FROM epg_programmes WHERE feed=?",new Object[]{feed});
            ContentValues stamp=new ContentValues();stamp.put("updated_at",updatedAt);
            if(editedEndpoint!=null)stamp.put("endpoint",cipher.seal(scope("endpoint",feed,""),editedEndpoint));
            db.update("epg_sources",stamp,"id=?",new String[]{feed});
            android.util.Log.i("LunaEPG","feed="+tag+" stage=import committing channels="+counts[0]+" parsed="+counts[1]+" retained="+counts[2]);
            db.setTransactionSuccessful();return counts[2];
        }finally{db.endTransaction();}
    }
    private static void importProgress(String tag,int[] counts,long[] last,long start){
        long now=System.nanoTime();
        if(now-last[0]<5_000_000_000L)return;
        last[0]=now;
        android.util.Log.i("LunaEPG","feed="+tag+" stage=import progress channels="+counts[0]+" parsed="+counts[1]+" retained="+counts[2]+" ms="+((now-start)/1000000));
    }
    public void bind(String source,String channelKey,String feed,String epgId,int shiftMinutes){
        if(blank(epgId)||shiftMinutes < -1440||shiftMinutes > 1440)throw new IllegalArgumentException("Invalid binding");
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.query("channels",new String[]{"id"},"source=? AND channel_key=?",new String[]{source,channelKey},null,null,null)){
                if(!c.moveToFirst())throw new IllegalArgumentException("Unknown IPTV channel");
            }
            try(Cursor c=db.query("epg_channels",new String[]{"channel_id"},"feed=? AND channel_id=?",new String[]{feed,epgId},null,null,null)){
                if(!c.moveToFirst())throw new IllegalArgumentException("Unknown guide channel");
            }
            ContentValues row=new ContentValues();row.put("source",source);row.put("channel_key",channelKey);row.put("feed",feed);
            row.put("epg_id",epgId);row.put("shift_minutes",shiftMinutes);
            db.insertWithOnConflict("epg_bindings",null,row,SQLiteDatabase.CONFLICT_REPLACE);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    public void unbind(String source,String channelKey){
        owner.getWritableDatabase().delete("epg_bindings","source=? AND channel_key=?",new String[]{source,channelKey});
    }
    /** Explicit mapping wins. Exact ID uses feed priority; name requires uniqueness within best matching feed. */
    public EpgMatch match(String source,String channelKey){
        SQLiteDatabase db=owner.getReadableDatabase();
        String id,name;
        try(Cursor c=db.rawQuery("SELECT c.tvg_id,c.name FROM channels c JOIN sources s ON s.id=c.source WHERE c.source=? AND c.channel_key=? AND s.enabled=1",new String[]{source,channelKey})){
            if(!c.moveToFirst())return null;id=c.getString(0);name=c.getString(1);
        }
        try(Cursor c=db.rawQuery("SELECT b.feed,b.epg_id,b.shift_minutes+s.shift_minutes,(s.enabled=1 AND (s.owner_source IS NULL OR EXISTS(SELECT 1 FROM sources o WHERE o.id=s.owner_source AND o.enabled=1))),EXISTS(SELECT 1 FROM epg_channels e WHERE e.feed=b.feed AND e.channel_id=b.epg_id) FROM epg_bindings b JOIN epg_sources s ON s.id=b.feed WHERE b.source=? AND b.channel_key=?",new String[]{source,channelKey})){
            if(c.moveToFirst())return c.getInt(3)!=0&&c.getInt(4)!=0?new EpgMatch(c.getString(0),c.getString(1),c.getInt(2),true):null;
        }
        if(!blank(id)){
            try(Cursor c=db.rawQuery("SELECT e.feed,e.channel_id,s.shift_minutes FROM epg_channels e JOIN epg_sources s ON s.id=e.feed WHERE s.enabled=1 AND e.channel_id=? AND (s.owner_source IS NULL OR s.owner_source=?) ORDER BY CASE WHEN s.owner_source IS NULL THEN 1 ELSE 0 END,s.priority,s.id LIMIT 1",new String[]{id,source})){
                if(c.moveToFirst())return new EpgMatch(c.getString(0),c.getString(1),c.getInt(2),false);
            }
        }
        if(blank(name))return null;
        try(Cursor c=db.rawQuery("SELECT n.feed,n.channel_id,s.shift_minutes FROM epg_names n JOIN epg_sources s ON s.id=n.feed WHERE s.enabled=1 AND n.normalized=? AND (s.owner_source IS NULL OR s.owner_source=?) ORDER BY CASE WHEN s.owner_source IS NULL THEN 1 ELSE 0 END,s.priority,s.id,n.channel_id LIMIT 2",new String[]{normalized(name),source})){
            if(!c.moveToFirst())return null;
            EpgMatch m=new EpgMatch(c.getString(0),c.getString(1),c.getInt(2),false);
            if(c.moveToNext()&&m.feedId.equals(c.getString(0)))return null;
            return m;
        }
    }
    /** Half-open overlap query, including programmes spanning the requested window. */
    public List<EpgProgramme> programmes(EpgMatch match,long from,long until,int limit){
        if(from>=until||limit<1||limit>2000)throw new IllegalArgumentException("Invalid EPG query");
        if(match==null)return Collections.emptyList();
        long shift=match.shiftMinutes*MINUTE;
        List<EpgProgramme> out=new ArrayList<>();
        String sql="SELECT p.start_ms,p.end_ms,p.title,p.description,p.category,p.icon FROM epg_programmes p JOIN epg_sources s ON s.id=p.feed WHERE s.enabled=1 AND (s.owner_source IS NULL OR EXISTS(SELECT 1 FROM sources o WHERE o.id=s.owner_source AND o.enabled=1)) AND p.feed=? AND p.channel_id=? AND p.end_ms>? AND p.start_ms<? ORDER BY p.start_ms,p.end_ms,p.title LIMIT ?";
        try(Cursor c=owner.getReadableDatabase().rawQuery(sql,new String[]{match.feedId,match.channelId,Long.toString(Math.subtractExact(from,shift)),Long.toString(Math.subtractExact(until,shift)),Integer.toString(limit)})){
            while(c.moveToNext()){
                long start=c.getLong(0),end=c.getLong(1);String title=c.getString(2);
                out.add(new EpgProgramme(match.channelId,Math.addExact(start,shift),Math.addExact(end,shift),title,c.getString(3),c.getString(4),
                    icon("programme-icon",match.feedId,programmeKey(match.channelId,start,end,title),c.getBlob(5))));
            }
        }
        return Collections.unmodifiableList(out);
    }
    public EpgProgramme current(EpgMatch match,long now){
        List<EpgProgramme> entries=programmes(match,now,Math.addExact(now,1),2000);
        return entries.isEmpty()?null:entries.get(entries.size()-1);
    }
}
