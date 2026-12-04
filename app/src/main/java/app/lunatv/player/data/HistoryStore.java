package app.lunatv.player.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.HistoryEntry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded, local live-channel MRU history. Source/key remain stable across catalogue refresh. */
public final class HistoryStore {
    public static final int LIMIT=100;
    private final ChannelDb owner;
    HistoryStore(ChannelDb owner){this.owner=owner;}
    static void create(SQLiteDatabase db){
        db.execSQL("CREATE TABLE IF NOT EXISTS channel_history (id INTEGER PRIMARY KEY AUTOINCREMENT,source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE,channel_key TEXT NOT NULL,viewed_at INTEGER NOT NULL,UNIQUE(source,channel_key))");
    }
    /** Returns false for a channel which is no longer active/visible. No URL is read or persisted. */
    public boolean record(String source,String key,long viewedAt){
        if(viewedAt<=0)throw new IllegalArgumentException("Invalid viewing time");
        SQLiteDatabase db=owner.getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.rawQuery("SELECT 1 FROM channels c JOIN sources s ON s.id=c.source LEFT JOIN channel_preferences p ON p.source=c.source AND p.channel_key=c.channel_key WHERE c.source=? AND c.channel_key=? AND s.enabled=1 AND COALESCE(p.hidden,0)=0",new String[]{source,key})){
                if(!c.moveToFirst())return false;
            }
            ContentValues row=new ContentValues();row.put("source",source);row.put("channel_key",key);row.put("viewed_at",viewedAt);
            if(db.insertWithOnConflict("channel_history",null,row,SQLiteDatabase.CONFLICT_REPLACE)<0)throw new IllegalStateException("History insert failed");
            db.execSQL("DELETE FROM channel_history WHERE id NOT IN (SELECT id FROM channel_history ORDER BY id DESC LIMIT "+LIMIT+")");
            db.setTransactionSuccessful();return true;
        }finally{db.endTransaction();}
    }
    public List<HistoryEntry> entries(){
        List<HistoryEntry> out=new ArrayList<>();
        try(Cursor c=owner.getReadableDatabase().rawQuery("SELECT source,channel_key,viewed_at FROM channel_history ORDER BY id DESC LIMIT "+LIMIT,null)){
            while(c.moveToNext())out.add(new HistoryEntry(c.getString(0),c.getString(1),c.getLong(2)));
        }
        return Collections.unmodifiableList(out);
    }
    public void clear(){owner.getWritableDatabase().delete("channel_history",null,null);}
}
