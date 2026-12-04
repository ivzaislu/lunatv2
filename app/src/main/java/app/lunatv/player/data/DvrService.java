package app.lunatv.player.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.*;
import java.util.*;
import org.json.*;

/** Blocking, network-free DVR repository/state machine. Invoke on a worker, not the UI thread. */
public final class DvrService {
    public static final class Claim {
        public final DvrJob job;
        private final String token;
        private final long settingsRevision;
        private Claim(DvrJob job,String token,long settingsRevision){this.job=job;this.token=token;this.settingsRevision=settingsRevision;}
    }
    private final ChannelDb helper;
    private final SecretCipher cipher;
    private final DvrSettings settings;
    DvrService(ChannelDb db,SecretCipher cipher,DvrSettings settings){helper=db;this.cipher=cipher;this.settings=Objects.requireNonNull(settings);}
    static void create(SQLiteDatabase db){
        // History/recorded files survive source removal. Claims explicitly validate source availability.
        db.execSQL("CREATE TABLE IF NOT EXISTS dvr_jobs (id TEXT PRIMARY KEY NOT NULL, source TEXT NOT NULL, channel_key TEXT NOT NULL, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, capture_start INTEGER NOT NULL, capture_end INTEGER NOT NULL, due_ms INTEGER NOT NULL, created_ms INTEGER NOT NULL, updated_ms INTEGER NOT NULL, started_ms INTEGER NOT NULL DEFAULT 0, bytes_written INTEGER NOT NULL DEFAULT 0, revision INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL, reason TEXT NOT NULL, run_token TEXT, payload BLOB NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS dvr_due ON dvr_jobs(state,due_ms,capture_end)");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS dvr_one_writer ON dvr_jobs(state) WHERE state='RECORDING'");
    }
    static void createPlayback(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS dvr_progress (job TEXT PRIMARY KEY NOT NULL REFERENCES dvr_jobs(id) ON DELETE CASCADE, position_ms INTEGER NOT NULL, duration_ms INTEGER NOT NULL, completed INTEGER NOT NULL)");}
    public static final class Progress {
        public final long positionMs,durationMs;public final boolean completed;
        private Progress(long position,long duration,boolean completed){positionMs=position;durationMs=duration;this.completed=completed;}
    }
    public Progress playback(String id){
        try(Cursor c=helper.getReadableDatabase().rawQuery("SELECT position_ms,duration_ms,completed FROM dvr_progress WHERE job=?",new String[]{id})){
            if(!c.moveToFirst())return new Progress(0,0,false);boolean completed=c.getInt(2)!=0;return new Progress(settings.resume()&&!completed?c.getLong(0):0,c.getLong(1),completed);
        }
    }
    public boolean savePlayback(String id,long position,long duration,boolean completed){
        if(position<0||duration<0||(duration>0&&position>duration))throw new IllegalArgumentException("Invalid recording progress");
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{DvrJob job=get(db,id);if(job==null||job.state!=DvrJob.State.COMPLETED){db.setTransactionSuccessful();return false;}
            ContentValues row=new ContentValues();row.put("job",id);row.put("position_ms",position);row.put("duration_ms",duration);row.put("completed",completed?1:0);db.insertWithOnConflict("dvr_progress",null,row,SQLiteDatabase.CONFLICT_REPLACE);db.setTransactionSuccessful();return true;
        }finally{db.endTransaction();}
    }
    /** Caller must first remove owned artifacts under DvrFiles' exclusive lock. */
    public boolean removeTerminal(String id){return helper.getWritableDatabase().delete("dvr_jobs","id=? AND state NOT IN ('SCHEDULED','RECORDING')",new String[]{id})==1;}
    static void invalidateSource(SQLiteDatabase db,String source,DvrJob.State state,DvrJob.Reason reason,boolean pending){
        db.execSQL("UPDATE dvr_jobs SET state=?,reason=?,updated_ms=?,run_token=NULL,revision=revision+1 WHERE source=? AND "+(pending?"state IN ('SCHEDULED','RECORDING')":"state='RECORDING'"),new Object[]{state.name(),reason.name(),System.currentTimeMillis(),source});
    }
    private static String scope(String source,String id){return SecretCipher.scope("dvr",source,id);}
    private JSONObject payload(Cursor c){
        try{return new JSONObject(cipher.open(scope(c.getString(c.getColumnIndexOrThrow("source")),c.getString(c.getColumnIndexOrThrow("id"))),c.getBlob(c.getColumnIndexOrThrow("payload"))));}
        catch(JSONException invalid){throw new SecretStorageException();}
    }
    private DvrJob read(Cursor c){
        JSONObject p=payload(c);
        return new DvrJob(s(c,"id"),s(c,"source"),s(c,"channel_key"),p.optString("title"),p.optString("channel"),n(c,"start_ms"),n(c,"end_ms"),n(c,"capture_start"),n(c,"capture_end"),n(c,"due_ms"),n(c,"created_ms"),n(c,"updated_ms"),n(c,"started_ms"),n(c,"bytes_written"),n(c,"revision"),DvrJob.State.valueOf(s(c,"state")),DvrJob.Reason.valueOf(s(c,"reason")));
    }
    private static String s(Cursor c,String key){return c.getString(c.getColumnIndexOrThrow(key));}
    private static long n(Cursor c,String key){return c.getLong(c.getColumnIndexOrThrow(key));}
    private DvrJob get(SQLiteDatabase db,String id){try(Cursor c=db.query("dvr_jobs",null,"id=?",new String[]{id},null,null,null)){return c.moveToFirst()?read(c):null;}}
    public DvrJob get(String id){return get(helper.getReadableDatabase(),id);}
    public List<DvrJob> list(int limit,int offset){
        if(limit<1||limit>100||offset<0||offset>1000)throw new IllegalArgumentException("Invalid DVR page");
        List<DvrJob> out=new ArrayList<>();
        try(Cursor c=helper.getReadableDatabase().query("dvr_jobs",null,null,null,null,null,"capture_start DESC,id",offset+","+limit)){while(c.moveToNext())out.add(read(c));}return Collections.unmodifiableList(out);
    }
    private static void field(StringBuilder b,String value){if(value==null){b.append("-1:");return;}b.append(value.length()).append(':').append(value);}
    private static void headers(StringBuilder b,Map<String,String> headers){field(b,""+headers.size());for(Map.Entry<String,String> e:new TreeMap<>(headers).entrySet()){field(b,e.getKey());field(b,e.getValue());}}
    private static String signature(SourceConfiguration config,StoredChannel channel){
        StringBuilder b=new StringBuilder();field(b,config.source.id);field(b,config.source.type.name());field(b,config.source.endpoint);headers(b,config.source.requestHeaders);
        field(b,config.username);field(b,config.password);field(b,config.registeredMac);field(b,config.outputFormat);field(b,config.catalogueMode);
        field(b,channel.channel.url);headers(b,channel.channel.headers);field(b,channel.channel.attributes.get("stalker_cmd"));return ChannelIdentity.digest(b.toString());
    }
    private SourceConfiguration configuration(String source){try{return helper.configuration(source);}catch(IllegalArgumentException deleted){return null;}}
    private DvrJob.Reason availability(SQLiteDatabase db,DvrJob job){
        StoredChannel channel=helper.enabledChannel(job.sourceId,job.channelKey);SourceConfiguration config=configuration(job.sourceId);
        if(channel==null||config==null)return DvrJob.Reason.SOURCE_UNAVAILABLE;
        try(Cursor c=db.query("dvr_jobs",null,"id=?",new String[]{job.id},null,null,null)){
            if(!c.moveToFirst()||!signature(config,channel).equals(payload(c).optString("signature")))return DvrJob.Reason.SOURCE_CHANGED;
        }
        return DvrJob.Reason.NONE;
    }
    private static String title(String text){String value=text==null?"":text.trim();return value.length()>512?value.substring(0,512):value;}
    public static final class Prepared {
        public final DvrJob job;public final boolean created;
        private Prepared(DvrJob job,boolean created){this.job=job;this.created=created;}
    }
    public DvrJob schedule(SourceConfiguration expected,String channelKey,String title,long start,long end,long now)throws DvrException{
        return prepare(expected,channelKey,title,start,end,now).job;
    }
    /** Reports creation atomically, so a screen cannot cancel a pre-existing plan as its own preparation. */
    public Prepared prepare(SourceConfiguration expected,String channelKey,String title,long start,long end,long now)throws DvrException{
        if(expected==null||channelKey==null||channelKey.isEmpty())throw new DvrException(DvrException.Kind.INVALID_SCHEDULE);
        DvrPolicy.Window window=DvrPolicy.window(start,end,now,settings.beforeMinutes(),settings.afterMinutes());
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            if(!settings.enabled())throw new DvrException(DvrException.Kind.DISABLED);
            SourceConfiguration current=configuration(expected.source.id);StoredChannel channel=helper.enabledChannel(expected.source.id,channelKey);
            if(current==null||channel==null)throw new DvrException(DvrException.Kind.SOURCE_UNAVAILABLE);
            if(!SourceService.sameConnection(expected,current))throw new DvrException(DvrException.Kind.SOURCE_CHANGED);
            String fingerprint=signature(current,channel);
            try(Cursor c=db.rawQuery("SELECT * FROM dvr_jobs WHERE source=? AND channel_key=? AND start_ms=? AND end_ms=? AND state IN ('SCHEDULED','RECORDING')",new String[]{expected.source.id,channelKey,""+start,""+end})){
                if(c.moveToFirst()){
                    if(!fingerprint.equals(payload(c).optString("signature")))throw new DvrException(DvrException.Kind.SOURCE_CHANGED);
                    DvrJob duplicate=read(c);db.setTransactionSuccessful();return new Prepared(duplicate,false);
                }
            }
            try(Cursor c=db.rawQuery("SELECT 1 FROM dvr_jobs WHERE state IN ('SCHEDULED','RECORDING') AND capture_start<? AND capture_end>? LIMIT 1",new String[]{""+window.end,""+window.start})){if(c.moveToFirst())throw new DvrException(DvrException.Kind.CONFLICT);}
            try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM dvr_jobs",null)){c.moveToFirst();if(c.getLong(0)>=1000)throw new DvrException(DvrException.Kind.LIMIT);}
            String id=UUID.randomUUID().toString();JSONObject p=new JSONObject();
            try{p.put("title",title(title));p.put("channel",title(channel.displayChannel().name));p.put("signature",fingerprint);}catch(JSONException invalid){throw new SecretStorageException();}
            ContentValues row=new ContentValues();row.put("id",id);row.put("source",current.source.id);row.put("channel_key",channelKey);row.put("start_ms",start);row.put("end_ms",end);row.put("capture_start",window.start);row.put("capture_end",window.end);row.put("due_ms",window.due);row.put("created_ms",now);row.put("updated_ms",now);row.put("state","SCHEDULED");row.put("reason","NONE");row.put("payload",cipher.seal(scope(current.source.id,id),p.toString()));
            db.insertOrThrow("dvr_jobs",null,row);DvrJob job=get(db,id);db.setTransactionSuccessful();return new Prepared(job,true);
        }finally{db.endTransaction();}
    }
    private static void end(SQLiteDatabase db,String id,DvrJob.State state,DvrJob.Reason reason,long now){
        db.execSQL("UPDATE dvr_jobs SET state=?,reason=?,updated_ms=?,run_token=NULL,revision=revision+1 WHERE id=?",new Object[]{state.name(),reason.name(),now,id});
    }
    private static void missed(SQLiteDatabase db,long now){
        db.execSQL("UPDATE dvr_jobs SET state='MISSED',reason='WINDOW_EXPIRED',updated_ms=?,revision=revision+1 WHERE state='SCHEDULED' AND capture_end<=?",new Object[]{now,now});
    }
    /** Claims at most one due job. No network request or actual recorder is started here. */
    public Claim claimNext(long now){
        return claimNext(now,null);
    }
    /** Future plans only: immediate jobs remain owned by the initiating activity/service. */
    public DvrJob nextPlanned(long now,String excluded){
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            missed(db,now);
            if(!settings.enabled())db.execSQL("UPDATE dvr_jobs SET state='CANCELLED',reason='DISABLED',updated_ms=?,revision=revision+1 WHERE state='SCHEDULED'",new Object[]{now});
            for(int i=0;i<1000;i++){
                DvrJob job;try(Cursor c=db.rawQuery("SELECT * FROM dvr_jobs WHERE state='SCHEDULED' AND due_ms>created_ms AND id<>? ORDER BY due_ms,id LIMIT 1",new String[]{excluded==null?"":excluded})){if(!c.moveToFirst()){db.setTransactionSuccessful();return null;}job=read(c);}
                if(DvrPolicy.tooLate(job.dueMs,now)){end(db,job.id,DvrJob.State.MISSED,DvrJob.Reason.TOO_LATE,now);continue;}
                DvrJob.Reason reason=availability(db,job);
                if(reason!=DvrJob.Reason.NONE){end(db,job.id,DvrJob.State.FAILED,reason,now);continue;}
                db.setTransactionSuccessful();return job;
            }
            db.setTransactionSuccessful();return null;
        }finally{db.endTransaction();}
    }
    public void missPlanned(long now,boolean onlyDue,DvrJob.Reason reason){
        if(reason!=DvrJob.Reason.PROCESS_RESTART&&reason!=DvrJob.Reason.SYSTEM_RESTRICTED)throw new IllegalArgumentException();
        helper.getWritableDatabase().execSQL("UPDATE dvr_jobs SET state='MISSED',reason=?,updated_ms=?,revision=revision+1 WHERE state='SCHEDULED' AND due_ms>created_ms"+(onlyDue?" AND due_ms<=?":""),onlyDue?new Object[]{reason.name(),now,now}:new Object[]{reason.name(),now});
    }
    public void cancelScheduled(long now){helper.getWritableDatabase().execSQL("UPDATE dvr_jobs SET state='CANCELLED',reason='DISABLED',updated_ms=?,revision=revision+1 WHERE state='SCHEDULED' AND created_ms<=?",new Object[]{now,now});}
    public Claim claimNext(long now,String requestedId){
        if(now<=0)throw new IllegalArgumentException("Invalid DVR clock");
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            missed(db,now);if(!settings.enabled()){db.setTransactionSuccessful();return null;}
            try(Cursor c=db.rawQuery("SELECT 1 FROM dvr_jobs WHERE state='RECORDING' LIMIT 1",null)){if(c.moveToFirst()){db.setTransactionSuccessful();return null;}}
            for(int i=0;i<1000;i++){
                DvrJob job;
                try(Cursor c=db.rawQuery("SELECT * FROM dvr_jobs WHERE state='SCHEDULED' AND due_ms<=?"+(requestedId==null?"":" AND id=?")+" ORDER BY due_ms,id LIMIT 1",requestedId==null?new String[]{""+now}:new String[]{""+now,requestedId})){if(!c.moveToFirst()){db.setTransactionSuccessful();return null;}job=read(c);}
                if(DvrPolicy.tooLate(job.dueMs,now)){end(db,job.id,DvrJob.State.MISSED,DvrJob.Reason.TOO_LATE,now);continue;}
                DvrJob.Reason reason=availability(db,job);if(reason!=DvrJob.Reason.NONE){end(db,job.id,DvrJob.State.FAILED,reason,now);continue;}
                try(Cursor c=db.rawQuery("SELECT COALESCE(SUM(bytes_written),0) FROM dvr_jobs",null)){c.moveToFirst();if(c.getLong(0)>=settings.bytesLimit()){end(db,job.id,DvrJob.State.FAILED,DvrJob.Reason.STORAGE,now);continue;}}
                String token=UUID.randomUUID().toString();ContentValues row=new ContentValues();row.put("state","RECORDING");row.put("run_token",token);row.put("started_ms",now);row.put("updated_ms",now);row.put("revision",job.revision+1);
                db.update("dvr_jobs",row,"id=? AND state='SCHEDULED'",new String[]{job.id});Claim claim=new Claim(get(db,job.id),token,settings.revision());db.setTransactionSuccessful();return claim;
            }
            db.setTransactionSuccessful();return null;
        }finally{db.endTransaction();}
    }
    private DvrJob authorized(SQLiteDatabase db,Claim claim,long now){
        if(claim==null||now<=0)return null;
        DvrJob job=get(db,claim.job.id);if(job==null||job.state!=DvrJob.State.RECORDING||job.revision!=claim.job.revision)return null;
        try(Cursor c=db.rawQuery("SELECT run_token FROM dvr_jobs WHERE id=?",new String[]{job.id})){if(!c.moveToFirst()||!claim.token.equals(c.getString(0)))return null;}
        if(!settings.enabled()||claim.settingsRevision!=settings.revision()){end(db,job.id,DvrJob.State.CANCELLED,DvrJob.Reason.DISABLED,now);return null;}
        DvrJob.Reason reason=availability(db,job);if(reason!=DvrJob.Reason.NONE){end(db,job.id,DvrJob.State.FAILED,reason,now);return null;}
        return job;
    }
    public boolean active(Claim claim,long now){
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{DvrJob job=authorized(db,claim,now);boolean active=job!=null&&now>=job.startedMs&&now<job.captureEndMs;db.setTransactionSuccessful();return active;}finally{db.endTransaction();}
    }
    public boolean owns(Claim claim,long now){
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{boolean owns=authorized(db,claim,now)!=null;db.setTransactionSuccessful();return owns;}finally{db.endTransaction();}
    }
    /** Resolve at execution time, with cancellation/source validation on both sides of provider IO. */
    public Channel resolve(Claim claim,SourceService sources,java.util.function.LongSupplier now)throws SourceException{
        if(!active(claim,now.getAsLong()))throw new SourceException(SourceException.Kind.CANCELLED);
        StoredChannel row=helper.enabledChannel(claim.job.sourceId,claim.job.channelKey);
        if(row==null)throw new SourceException(SourceException.Kind.CANCELLED);
        Channel stream=row.sourceType==IptvSource.Type.STALKER?sources.resolve(row.sourceId,row.key):row.displayChannel();
        if(!active(claim,now.getAsLong()))throw new SourceException(SourceException.Kind.CANCELLED);
        return stream;
    }
    /** File inventory is authoritative after process recovery; never changes a live recording. */
    public void reconcileFile(String id,long actualBytes,boolean ready,long now){
        if(actualBytes<0||now<=0)throw new IllegalArgumentException("Invalid recording artifact");
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{
            DvrJob job=get(db,id);if(job==null||!job.terminal()){db.setTransactionSuccessful();return;}
            boolean damaged=job.state==DvrJob.State.COMPLETED&&(!ready||actualBytes!=job.bytesWritten);
            if(actualBytes!=job.bytesWritten||damaged){
                ContentValues values=new ContentValues();values.put("bytes_written",actualBytes);values.put("updated_ms",now);values.put("revision",job.revision+1);
                if(damaged){values.put("state","FAILED");values.put("reason","STORAGE");}db.update("dvr_jobs",values,"id=?",new String[]{id});
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    /** Metadata accounting only. The future writer must enforce physical space before writing bytes. */
    public boolean progress(Claim claim,long bytes,long now){
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{
            DvrJob job=authorized(db,claim,now);if(job==null){db.setTransactionSuccessful();return false;}
            if(bytes<job.bytesWritten||now<job.updatedMs)throw new IllegalArgumentException("Non-monotonic DVR progress");
            long other;
            try(Cursor c=db.rawQuery("SELECT COALESCE(SUM(bytes_written),0) FROM dvr_jobs WHERE id<>?",new String[]{job.id})){c.moveToFirst();other=c.getLong(0);}
            if(other>settings.bytesLimit()||bytes>settings.bytesLimit()-other){end(db,job.id,DvrJob.State.FAILED,DvrJob.Reason.STORAGE,now);db.setTransactionSuccessful();return false;}
            ContentValues row=new ContentValues();row.put("bytes_written",bytes);row.put("updated_ms",now);db.update("dvr_jobs",row,"id=?",new String[]{job.id});db.setTransactionSuccessful();return true;
        }finally{db.endTransaction();}
    }
    public boolean complete(Claim claim,long now){
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{DvrJob job=authorized(db,claim,now);if(job==null){db.setTransactionSuccessful();return false;}
            boolean complete=now>=job.captureEndMs&&now>=job.updatedMs&&job.bytesWritten>0;
            end(db,job.id,complete?DvrJob.State.COMPLETED:DvrJob.State.FAILED,complete?DvrJob.Reason.NONE:DvrJob.Reason.INCOMPLETE,now);db.setTransactionSuccessful();return complete;
        }finally{db.endTransaction();}
    }
    public boolean fail(Claim claim,DvrJob.Reason reason,long now){
        if(reason!=DvrJob.Reason.NETWORK&&reason!=DvrJob.Reason.STORAGE&&reason!=DvrJob.Reason.UNSUPPORTED&&reason!=DvrJob.Reason.INCOMPLETE)throw new IllegalArgumentException("Invalid DVR failure code");
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{DvrJob job=authorized(db,claim,now);if(job==null){db.setTransactionSuccessful();return false;}end(db,job.id,DvrJob.State.FAILED,reason,now);db.setTransactionSuccessful();return true;}finally{db.endTransaction();}
    }
    public boolean cancel(String id,long now){
        if(now<=0)throw new IllegalArgumentException("Invalid DVR clock");
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{DvrJob job=get(db,id);if(job==null||job.terminal()){db.setTransactionSuccessful();return false;}end(db,id,DvrJob.State.CANCELLED,DvrJob.Reason.USER,now);db.setTransactionSuccessful();return true;}finally{db.endTransaction();}
    }
    /** A service/platform failure is not a successful recording or a user cancellation. */
    public void restrict(String id,long now){
        helper.getWritableDatabase().execSQL("UPDATE dvr_jobs SET state=CASE WHEN state='SCHEDULED' THEN 'MISSED' ELSE 'INTERRUPTED' END,reason='SYSTEM_RESTRICTED',updated_ms=?,run_token=NULL,revision=revision+1 WHERE id=? AND state IN ('SCHEDULED','RECORDING')",new Object[]{now,id});
    }
    public void interrupt(Claim claim,long now){
        if(claim!=null)helper.getWritableDatabase().execSQL("UPDATE dvr_jobs SET state='INTERRUPTED',reason='SYSTEM_RESTRICTED',updated_ms=?,run_token=NULL,revision=revision+1 WHERE id=? AND state='RECORDING' AND run_token=? AND revision=?",new Object[]{now,claim.job.id,claim.token,claim.job.revision});
    }
    /** Startup reconciliation only, before a new process starts any recording worker. */
    public void recoverInterrupted(long now){
        if(now<=0)throw new IllegalArgumentException("Invalid DVR clock");SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();
        try{db.execSQL("UPDATE dvr_jobs SET state='INTERRUPTED',reason='PROCESS_RESTART',updated_ms=?,run_token=NULL,revision=revision+1 WHERE state='RECORDING'",new Object[]{now});missed(db,now);db.setTransactionSuccessful();}finally{db.endTransaction();}
    }
}
