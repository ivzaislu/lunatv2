package app.lunatv.player.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import app.lunatv.player.model.Channel;
import java.util.ArrayList;
import java.util.List;

public final class ChannelDb extends SQLiteOpenHelper {
    public ChannelDb(Context context) { super(context, "lunatv.db", null, 1); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE channels (id INTEGER PRIMARY KEY, source TEXT NOT NULL, name TEXT NOT NULL, url TEXT NOT NULL, group_name TEXT NOT NULL, tvg_id TEXT, logo TEXT)");
        db.execSQL("CREATE INDEX channels_source ON channels(source)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Missing database migration");
    }
    public void replace(String source, List<Channel> channels) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("channels", "source=?", new String[]{source});
            for (Channel c : channels) {
                ContentValues row = new ContentValues();
                row.put("source", source); row.put("name", c.name); row.put("url", c.url);
                row.put("group_name", c.group); row.put("tvg_id", c.tvgId); row.put("logo", c.logo);
                db.insertOrThrow("channels", null, row);
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    public List<Channel> readAll() {
        List<Channel> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT name,url,group_name,tvg_id,logo FROM channels ORDER BY id", null)) {
            while (c.moveToNext()) list.add(new Channel(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)));
        }
        return list;
    }
}
