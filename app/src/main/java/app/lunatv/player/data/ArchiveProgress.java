package app.lunatv.player.data;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
final class ArchiveProgress {
    static void create(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS archive_progress (source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, channel_key TEXT NOT NULL, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, position_ms INTEGER NOT NULL, viewed_at INTEGER NOT NULL, PRIMARY KEY(source,channel_key,start_ms,end_ms))");}
    static long position(SQLiteDatabase db,String source,String key,long start,long end){
        try(Cursor c=db.rawQuery("SELECT position_ms FROM archive_progress WHERE source=? AND channel_key=? AND start_ms=? AND end_ms=?",new String[]{source,key,""+start,""+end})){long p=c.moveToFirst()?c.getLong(0):0;return p>=0&&p<end-start?p:0;}
    }
    static void save(SQLiteDatabase db,String source,String key,long start,long end,long position,long now){
        if(start<0||end<=start||position<0||position>end-start||now<=0)throw new IllegalArgumentException("Invalid archive progress");
        ContentValues row=new ContentValues();row.put("source",source);row.put("channel_key",key);row.put("start_ms",start);row.put("end_ms",end);row.put("position_ms",position);row.put("viewed_at",now);
        db.insertWithOnConflict("archive_progress",null,row,SQLiteDatabase.CONFLICT_REPLACE);
        db.execSQL("DELETE FROM archive_progress WHERE rowid NOT IN (SELECT rowid FROM archive_progress ORDER BY viewed_at DESC,rowid DESC LIMIT 100)");
    }
}
