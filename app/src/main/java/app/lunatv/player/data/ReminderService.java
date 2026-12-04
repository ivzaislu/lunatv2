package app.lunatv.player.data;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.content.ContentValues;
import app.lunatv.player.model.*;
import java.util.*;
import org.json.*;
/** Durable, blocking, network-free EPG reminder repository. Notification delivery is separate. */
public final class ReminderService {
    public static final long HORIZON=30*24*60*60*1000L,GRACE=120000;
    private final ChannelDb helper;private final SecretCipher cipher;private final ReminderSettings settings;
    ReminderService(ChannelDb helper,SecretCipher cipher,ReminderSettings settings){this.helper=helper;this.cipher=cipher;this.settings=settings;}
    static void create(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS programme_reminders (id TEXT PRIMARY KEY NOT NULL,source TEXT NOT NULL,channel_key TEXT NOT NULL,start_ms INTEGER NOT NULL,end_ms INTEGER NOT NULL,due_ms INTEGER NOT NULL,created_ms INTEGER NOT NULL,revision INTEGER NOT NULL DEFAULT 0,state TEXT NOT NULL,reason TEXT NOT NULL,payload BLOB NOT NULL)");db.execSQL("CREATE INDEX IF NOT EXISTS reminder_due ON programme_reminders(state,due_ms,id)");}
    private static String scope(String source,String id){return SecretCipher.scope("reminder",source,id);}
    private JSONObject payload(Cursor c){try{return new JSONObject(cipher.open(scope(c.getString(c.getColumnIndexOrThrow("source")),c.getString(c.getColumnIndexOrThrow("id"))),c.getBlob(c.getColumnIndexOrThrow("payload"))));}catch(JSONException invalid){throw new SecretStorageException();}}
    private static String s(Cursor c,String key){return c.getString(c.getColumnIndexOrThrow(key));}private static long n(Cursor c,String key){return c.getLong(c.getColumnIndexOrThrow(key));}
    private ProgrammeReminder read(Cursor c){JSONObject p=payload(c);return new ProgrammeReminder(s(c,"id"),s(c,"source"),s(c,"channel_key"),p.optString("title"),p.optString("channel"),n(c,"start_ms"),n(c,"end_ms"),n(c,"due_ms"),n(c,"revision"),ProgrammeReminder.State.valueOf(s(c,"state")),ProgrammeReminder.Reason.valueOf(s(c,"reason")));}
    private ProgrammeReminder get(SQLiteDatabase db,String id){try(Cursor c=db.query("programme_reminders",null,"id=?",new String[]{id},null,null,null)){return c.moveToFirst()?read(c):null;}}
    public ProgrammeReminder get(String id){return get(helper.getReadableDatabase(),id);}
    public List<ProgrammeReminder> list(int offset){if(offset<0||offset>900)throw new IllegalArgumentException();List<ProgrammeReminder> result=new ArrayList<>();try(Cursor c=helper.getReadableDatabase().query("programme_reminders",null,null,null,null,null,"start_ms DESC,id",offset+",100")){while(c.moveToNext())result.add(read(c));}return result;}
    private SourceConfiguration configuration(String source){try{return helper.configuration(source);}catch(IllegalArgumentException deleted){return null;}}
    private ProgrammeReminder.Reason reason(SQLiteDatabase db,ProgrammeReminder row){
        if(!settings.enabled())return ProgrammeReminder.Reason.DISABLED;
        StoredChannel channel=helper.enabledChannel(row.source,row.key);SourceConfiguration config=configuration(row.source);if(channel==null||config==null)return ProgrammeReminder.Reason.SOURCE_UNAVAILABLE;
        try(Cursor c=db.query("programme_reminders",null,"id=?",new String[]{row.id},null,null,null)){if(!c.moveToFirst())return ProgrammeReminder.Reason.SOURCE_UNAVAILABLE;JSONObject p=payload(c);if(p.optLong("settings_revision",-1)!=settings.revision())return ProgrammeReminder.Reason.DISABLED;if(!p.optString("signature").equals(DvrService.signature(config,channel)))return ProgrammeReminder.Reason.SOURCE_CHANGED;}
        return ProgrammeReminder.Reason.NONE;
    }
    private static String text(String value){String v=value==null?"":value.trim();return v.length()>512?v.substring(0,512):v;}
    public ProgrammeReminder add(String source,String key,EpgProgramme programme,long now){
        if(now<=0||programme==null||programme.startMillis<=now||programme.endMillis<=programme.startMillis||programme.startMillis-now>HORIZON)throw new IllegalArgumentException("Invalid reminder window");
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{
            if(!settings.enabled())throw new IllegalStateException("Reminders disabled");StoredChannel channel=helper.enabledChannel(source,key);SourceConfiguration config=configuration(source);if(channel==null||config==null)throw new IllegalArgumentException("Channel unavailable");
            try(Cursor c=db.query("programme_reminders",null,"source=? AND channel_key=? AND start_ms=? AND end_ms=? AND state IN ('PENDING','POSTING','SENT')",new String[]{source,key,""+programme.startMillis,""+programme.endMillis},null,null,null)){if(c.moveToFirst()){ProgrammeReminder duplicate=read(c);db.setTransactionSuccessful();return duplicate;}}
            try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM programme_reminders",null)){c.moveToFirst();if(c.getLong(0)>=1000)throw new IllegalStateException("Reminder limit");}
            String id=UUID.randomUUID().toString();JSONObject p=new JSONObject();try{p.put("title",text(programme.title));p.put("channel",text(channel.displayChannel().name));p.put("signature",DvrService.signature(config,channel));p.put("settings_revision",settings.revision());}catch(JSONException invalid){throw new SecretStorageException();}
            ContentValues row=new ContentValues();row.put("id",id);row.put("source",source);row.put("channel_key",key);row.put("start_ms",programme.startMillis);row.put("end_ms",programme.endMillis);row.put("due_ms",Math.max(now,programme.startMillis-settings.minutes()*60000L));row.put("created_ms",now);row.put("state","PENDING");row.put("reason","NONE");row.put("payload",cipher.seal(scope(source,id),p.toString()));db.insertOrThrow("programme_reminders",null,row);ProgrammeReminder result=get(db,id);db.setTransactionSuccessful();return result;
        }finally{db.endTransaction();}
    }
    private static void end(SQLiteDatabase db,String id,String state,String reason){db.execSQL("UPDATE programme_reminders SET state=?,reason=?,revision=revision+1 WHERE id=?",new Object[]{state,reason,id});}
    public ProgrammeReminder next(long now){
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{for(int i=0;i<1000;i++){
            ProgrammeReminder row;try(Cursor c=db.query("programme_reminders",null,"state='PENDING'",null,null,null,"due_ms,id","1")){if(!c.moveToFirst()){db.setTransactionSuccessful();return null;}row=read(c);}
            ProgrammeReminder.Reason reason=reason(db,row);if(reason==ProgrammeReminder.Reason.NONE&&(now>=row.end||now-row.due>GRACE))reason=ProgrammeReminder.Reason.TOO_LATE;
            if(reason!=ProgrammeReminder.Reason.NONE){end(db,row.id,reason==ProgrammeReminder.Reason.DISABLED?"CANCELLED":"MISSED",reason.name());continue;}db.setTransactionSuccessful();return row;
        }db.setTransactionSuccessful();return null;}finally{db.endTransaction();}
    }
    public ProgrammeReminder claim(String id,long revision,long now){SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{
        ProgrammeReminder row=get(db,id);if(row==null||row.state!=ProgrammeReminder.State.PENDING||row.revision!=revision||now<row.due||now>=row.end||now-row.due>GRACE||reason(db,row)!=ProgrammeReminder.Reason.NONE){db.setTransactionSuccessful();return null;}
        end(db,id,"POSTING","NONE");ProgrammeReminder claimed=get(db,id);db.setTransactionSuccessful();return claimed;
    }finally{db.endTransaction();}}
    public boolean finish(ProgrammeReminder row,boolean posted,long now){if(now<=0)throw new IllegalArgumentException();SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{ProgrammeReminder current=get(db,row.id);if(current==null||current.state!=ProgrammeReminder.State.POSTING||current.revision!=row.revision){db.setTransactionSuccessful();return false;}ProgrammeReminder.Reason reason=reason(db,current);if(reason==ProgrammeReminder.Reason.NONE){if(now<current.due)reason=ProgrammeReminder.Reason.CLOCK_CHANGED;else if(now>=current.end||now-current.due>GRACE)reason=ProgrammeReminder.Reason.TOO_LATE;}if(reason==ProgrammeReminder.Reason.NONE)reason=posted?ProgrammeReminder.Reason.NONE:ProgrammeReminder.Reason.SYSTEM_RESTRICTED;end(db,row.id,reason==ProgrammeReminder.Reason.NONE?"SENT":"MISSED",reason.name());db.setTransactionSuccessful();return reason==ProgrammeReminder.Reason.NONE;}finally{db.endTransaction();}}
    public void recover(long now,boolean boot){recover(now,boot,ProgrammeReminder.Reason.PROCESS_RESTART);}
    public void recover(long now,boolean boot,ProgrammeReminder.Reason reason){
        if(reason!=ProgrammeReminder.Reason.PROCESS_RESTART&&reason!=ProgrammeReminder.Reason.DELIVERY_UNCONFIRMED)throw new IllegalArgumentException();
        SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{db.execSQL("UPDATE programme_reminders SET state='MISSED',reason=?,revision=revision+1 WHERE state='POSTING'",new Object[]{reason.name()});if(boot)db.execSQL("UPDATE programme_reminders SET state='MISSED',reason='PROCESS_RESTART',revision=revision+1 WHERE state='PENDING' AND due_ms<=?",new Object[]{now});db.setTransactionSuccessful();}finally{db.endTransaction();}
    }
    public void restrict(){helper.getWritableDatabase().execSQL("UPDATE programme_reminders SET state='MISSED',reason='SYSTEM_RESTRICTED',revision=revision+1 WHERE state='PENDING'");}
    public void disable(long revision){SQLiteDatabase db=helper.getWritableDatabase();db.beginTransaction();try{List<String> cancelled=new ArrayList<>();try(Cursor c=db.query("programme_reminders",null,"state IN ('PENDING','POSTING')",null,null,null,null)){while(c.moveToNext())if(payload(c).optLong("settings_revision",-1)<revision)cancelled.add(s(c,"id"));}for(String id:cancelled)end(db,id,"CANCELLED","DISABLED");db.setTransactionSuccessful();}finally{db.endTransaction();}}
    public int offsetOf(String id){ProgrammeReminder row=get(id);if(row==null)return -1;try(Cursor c=helper.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM programme_reminders WHERE start_ms>? OR (start_ms=? AND id<?)",new String[]{""+row.start,""+row.start,id})){c.moveToFirst();return c.getInt(0);}}
    public void cancel(String id){helper.getWritableDatabase().execSQL("UPDATE programme_reminders SET state='CANCELLED',reason='USER',revision=revision+1 WHERE id=? AND state IN ('PENDING','POSTING')",new Object[]{id});}
    public void delete(String id){helper.getWritableDatabase().delete("programme_reminders","id=? AND state NOT IN ('PENDING','POSTING')",new String[]{id});}
}
