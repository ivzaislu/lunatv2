package app.lunatv.player.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import app.lunatv.player.model.Channel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Iterator;
import org.json.JSONObject;
import org.json.JSONException;

public final class ChannelDb extends SQLiteOpenHelper {
    public ChannelDb(Context context) { super(context, "lunatv.db", null, 2); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE channels (id INTEGER PRIMARY KEY, source TEXT NOT NULL, name TEXT NOT NULL, url TEXT NOT NULL, group_name TEXT NOT NULL, tvg_id TEXT, logo TEXT, provider_id TEXT NOT NULL DEFAULT '', channel_number TEXT NOT NULL DEFAULT '', catchup TEXT NOT NULL DEFAULT '', catchup_source TEXT NOT NULL DEFAULT '', catchup_days INTEGER NOT NULL DEFAULT 0, headers TEXT NOT NULL DEFAULT '{}', attributes TEXT NOT NULL DEFAULT '{}')");
        db.execSQL("CREATE INDEX channels_source ON channels(source)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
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
        if(oldVersion!=newVersion)throw new IllegalStateException("Missing database migration");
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
                row.put("provider_id",c.providerId); row.put("channel_number",c.number);
                row.put("catchup",c.catchup); row.put("catchup_source",c.catchupSource);
                row.put("catchup_days",c.catchupDays); row.put("headers",new JSONObject(c.headers).toString());
                row.put("attributes",new JSONObject(c.attributes).toString());
                db.insertOrThrow("channels", null, row);
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    public List<Channel> readAll() {
        List<Channel> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT name,url,group_name,tvg_id,logo,provider_id,channel_number,catchup,catchup_source,catchup_days,headers,attributes FROM channels ORDER BY id", null)) {
            while (c.moveToNext()) list.add(new Channel(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getInt(9), decode(c.getString(10)), decode(c.getString(11))));
        }
        return list;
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
