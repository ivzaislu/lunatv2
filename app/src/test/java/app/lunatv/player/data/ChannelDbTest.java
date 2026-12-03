package app.lunatv.player.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.ChannelPreferences;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import app.lunatv.player.model.StoredChannel;
import app.lunatv.player.model.SourceConfiguration;
import java.util.Arrays;
import java.util.Collections;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ChannelDbTest {
    private Context context;
    private ChannelDb db;
    private static final String NAME="catalogue-test.db";
    @Before public void setup(){context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());}
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private static IptvSource source(String id){return new IptvSource(id,IptvSource.Type.M3U,id,"https://example.test/list",Collections.emptyMap());}
    private static Channel channel(String id,String title,String url){
        return new Channel(title,url,"News","epg-"+id,"",id,"1","append","template",3,Collections.singletonMap("User-Agent","Synthetic"),Collections.emptyMap());
    }
    private static Playlist list(Channel... channels){return new Playlist(Arrays.asList(channels),Collections.emptyList(),Collections.emptyMap());}
    @Test public void refreshKeepsPreferencesAndStableRow(){
        IptvSource s=source("a");db.register(s);db.replace(s,list(channel("1","One","https://example.test/old")));
        StoredChannel old=db.channels(s.id,true,false).get(0);
        db.setPreferences(s.id,old.key,new ChannelPreferences(true,false,"Mine","Local",0));
        db.replace(s,list(channel("1","Provider name","https://example.test/new")));
        StoredChannel row=db.channels(s.id,false,true).get(0);
        assertEquals(old.rowId,row.rowId);assertEquals(old.key,row.key);
        assertEquals("Mine",row.displayChannel().name);assertEquals("Local",row.displayChannel().group);
        assertEquals("https://example.test/new",row.channel.url);assertEquals(3,row.channel.catchupDays);
        assertEquals("Synthetic",row.channel.headers.get("User-Agent"));
    }
    @Test public void separateSourcesAndCascadeDeletion(){
        IptvSource a=source("a"),b=source("b");db.register(a);db.register(b);
        db.replace(a,list(channel("1","One","https://example.test/a")));db.replace(b,list(channel("1","Two","https://example.test/b")));
        db.setSourceEnabled(a.id,false);assertEquals(1,db.readAll().size());assertEquals("Two",db.readAll().get(0).name);
        db.deleteSource(b.id);assertEquals(0,db.readAll().size());assertEquals(1,db.sources().size());
        assertTrue(db.channels(b.id,true,false).isEmpty());assertEquals(1,db.channels(a.id,true,false).size());
    }
    @Test public void missingChannelPreferencesReturnWhenChannelReturns(){
        IptvSource s=source("a");db.register(s);Channel one=channel("1","One","https://example.test/1"),two=channel("2","Two","https://example.test/2");
        db.replace(s,list(one,two));String key=db.channels(s.id,true,false).get(0).key;
        db.setPreferences(s.id,key,new ChannelPreferences(true,true,"Mine",null,9));
        assertEquals(1,db.readAll().size());db.replace(s,list(two));db.replace(s,list(two,one));
        StoredChannel row=db.channels(s.id,true,true).get(0);assertEquals(key,row.key);assertTrue(row.preferences.hidden);assertEquals("Mine",row.displayChannel().name);
    }
    @Test public void failedReplacementRollsBack(){
        IptvSource s=source("a");db.register(s);db.replace(s,list(channel("1","One","https://example.test/a")));
        try{db.replace(s,list(channel("2","Two","https://example.test/b"),channel("3",null,"https://example.test/c")));fail();}
        catch(RuntimeException expected){}
        assertEquals(1,db.readAll().size());assertEquals("One",db.readAll().get(0).name);
        try{db.replace(s,list());fail();}catch(IllegalArgumentException expected){}
        assertEquals(1,db.readAll().size());
    }
    @Test public void migrationFromV2AndLegacyRefresh(){
        db.close();SQLiteDatabase old=context.openOrCreateDatabase(NAME,0,null);
        old.execSQL("CREATE TABLE channels (id INTEGER PRIMARY KEY, source TEXT NOT NULL, name TEXT NOT NULL, url TEXT NOT NULL, group_name TEXT NOT NULL, tvg_id TEXT, logo TEXT, provider_id TEXT NOT NULL DEFAULT '', channel_number TEXT NOT NULL DEFAULT '', catchup TEXT NOT NULL DEFAULT '', catchup_source TEXT NOT NULL DEFAULT '', catchup_days INTEGER NOT NULL DEFAULT 0, headers TEXT NOT NULL DEFAULT '{}', attributes TEXT NOT NULL DEFAULT '{}')");
        old.execSQL("CREATE INDEX channels_source ON channels(source)");
        old.execSQL("INSERT INTO channels(source,name,url,group_name,tvg_id,logo) VALUES(?,?,?,?,?,?)",new Object[]{"https://example.test/list","Legacy","https://example.test/a","News","epg",""});
        old.setVersion(2);old.close();db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());
        assertEquals("Legacy",db.readAll().get(0).name);String id=db.sources().get(0).id;
        db.replace("https://example.test/list",Collections.singletonList(new Channel("Updated","https://example.test/b","News","epg","")));
        assertEquals(1,db.sources().size());assertEquals(id,db.sources().get(0).id);assertEquals("Updated",db.readAll().get(0).name);
    }
    @Test public void sensitiveFieldsEncryptedAndConfigurationRoundTrips(){
        IptvSource s=new IptvSource("a",IptvSource.Type.XTREAM,"Demo","https://example.test/secret-endpoint",Collections.singletonMap("Authorization","synthetic-header"));
        db.register(new SourceConfiguration(s,"user","synthetic-password","","TS","PAGED"));
        Channel c=channel("1","One","https://example.test/secret-stream");
        db.replace(s,new Playlist(Collections.singletonList(c),Collections.singletonList("https://example.test/secret-epg"),Collections.emptyMap()));
        SourceConfiguration config=db.configuration(s.id);
        assertEquals("synthetic-password",config.password);assertEquals(s.endpoint,config.source.endpoint);
        assertEquals("synthetic-header",config.source.requestHeaders.get("Authorization"));
        assertEquals("https://example.test/secret-epg",db.epgUrls(s.id).get(0));
        assertEquals(c.url,db.channels(s.id,true,false).get(0).channel.url);
        try(android.database.Cursor row=db.getReadableDatabase().rawQuery("SELECT url,logo,catchup_source,headers,attributes,protected_payload FROM channels",null)){
            assertTrue(row.moveToFirst());assertEquals("",row.getString(0));assertEquals("",row.getString(1));
            assertEquals("",row.getString(2));assertEquals("{}",row.getString(3));assertEquals("{}",row.getString(4));
            assertNotNull(row.getBlob(5));assertFalse(new String(row.getBlob(5),java.nio.charset.StandardCharsets.UTF_8).contains("secret-stream"));
        }
        db.deleteSource(s.id);assertThrows(IllegalArgumentException.class,()->db.configuration(s.id));
    }
    @Test public void lostKeyDoesNotReplaceExistingCatalogue(){
        IptvSource s=source("a");db.register(s);db.replace(s,list(channel("1","One","https://example.test/old")));db.close();
        db=new ChannelDb(context,NAME,new SecretCipher(create->{assertFalse(create);throw new java.security.GeneralSecurityException();}));
        assertThrows(SecretStorageException.class,()->db.configuration(s.id));
        assertThrows(SecretStorageException.class,()->db.replace(s,list(channel("2","Two","https://example.test/new"))));
        db.close();db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());
        assertEquals("One",db.readAll().get(0).name);
    }
    @Test public void corruptedCiphertextDoesNotDeleteRows(){
        IptvSource s=source("a");db.register(s);db.replace(s,list(channel("1","One","https://example.test/old")));
        db.getWritableDatabase().execSQL("UPDATE channels SET protected_payload=X'0102' WHERE source=?",new Object[]{s.id});
        assertThrows(SecretStorageException.class,()->db.readAll());
        try(android.database.Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM channels",null)){
            assertTrue(c.moveToFirst());assertEquals(1,c.getInt(0));
        }
    }
}
