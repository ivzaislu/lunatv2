package app.lunatv.player.data;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.Channel;
import app.lunatv.player.model.EpgMatch;
import app.lunatv.player.model.EpgProgramme;
import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class EpgStoreTest {
    private static final String NAME="epg-test.db";
    private static final long START=XmltvParser.dateMillis("20261204080000 +0000");
    private static final long HOUR=3600000L;
    private Context context;private ChannelDb db;private EpgStore epg;
    private IptvSource source;
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);
        db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());epg=db.epg();
        source=new IptvSource("iptv",IptvSource.Type.M3U,"TV","https://example.test",Collections.emptyMap());
        db.register(source);
    }
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private String channel(String name,String tvgId){
        db.replace(source,new Playlist(Collections.singletonList(new Channel(name,"https://example.test/live", "News",tvgId,"")),Collections.emptyList(),Collections.emptyMap()));
        return db.channels("iptv",true,false).get(0).key;
    }
    private void feed(String id,int priority,int shift){
        epg.register(new EpgSource(id,id,"https://example.test/"+id+"/secret",true,priority,shift,0));
    }
    private static String ch(String id,String name){return "<channel id='"+id+"'><display-name>"+name+"</display-name></channel>";}
    private static String programme(String id,String title,String start,String end){
        return "<programme channel='"+id+"' start='"+start+" +0000' stop='"+end+" +0000'><title>"+title+"</title><icon src='https://example.test/secret-icon'/></programme>";
    }
    private static String guide(String id,String name,String title){
        return "<tv>"+ch(id,name)+programme(id,title,"20261204080000","20261204090000")+"</tv>";
    }
    private int load(String id,String xml)throws IOException{
        return epg.replace(id,new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),START-24*HOUR,START+24*HOUR,100);
    }
    @Test public void exactIdPriorityAndShiftedBoundaries()throws Exception{
        String key=channel("Wrong name","one");feed("first",0,60);feed("second",10,0);
        load("first",guide("one","TV","First"));load("second",guide("one","TV","Second"));
        EpgMatch m=epg.match("iptv",key);
        assertEquals("first",m.feedId);assertEquals(60,m.shiftMinutes);
        assertNull(epg.current(m,START));assertEquals("First",epg.current(m,START+HOUR).title);
        assertNull(epg.current(m,START+2*HOUR));
        assertEquals(1,epg.programmes(m,START+HOUR+1,START+2*HOUR,20).size());
        epg.configure("first","First",false,0,60);
        assertEquals("second",epg.match("iptv",key).feedId);
    }
    @Test public void normalizedNameAndAmbiguity()throws Exception{
        String key=channel("  NEWS   HD ","missing");feed("feed",0,0);
        load("feed",guide("other","News HD","Title"));
        assertEquals("other",epg.match("iptv",key).channelId);
        load("feed","<tv>"+ch("other","News HD")+ch("duplicate","news hd")+programme("other","Title","20261204080000","20261204090000")+"</tv>");
        assertNull(epg.match("iptv",key));
    }
    @Test public void manualBindingSurvivesRefreshAndAddsShift()throws Exception{
        String key=channel("News","exact");feed("auto",0,0);feed("manual",1,15);
        load("auto",guide("exact","News","Auto"));load("manual",guide("override","Other","Manual"));
        epg.bind("iptv",key,"manual","override",45);
        EpgMatch m=epg.match("iptv",key);assertTrue(m.manual);assertEquals(60,m.shiftMinutes);
        load("manual",guide("override","Other","Updated"));
        assertEquals("Updated",epg.current(epg.match("iptv",key),START+HOUR).title);
        assertEquals(key,channel("Renamed","exact"));assertTrue(epg.match("iptv",key).manual);
        epg.configure("manual","Manual",false,1,15);assertNull(epg.match("iptv",key));
        epg.unbind("iptv",key);assertEquals("auto",epg.match("iptv",key).feedId);
    }
    @Test public void malformedAndEmptyImportsRollback()throws Exception{
        String key=channel("News","one");feed("feed",0,0);load("feed",guide("one","News","Old"));
        String broken="<tv>"+ch("one","News")+programme("one","New","20261204080000","20261204090000")+"<programme";
        assertThrows(IOException.class,()->load("feed",broken));
        assertThrows(IOException.class,()->load("feed","<tv></tv>"));
        assertEquals("Old",epg.current(epg.match("iptv",key),START).title);
        assertEquals(100,epg.sources().get(0).updatedAt);
    }
    @Test public void retentionAndMissingChannelDeclarations()throws Exception{
        String key=channel("News","one");feed("feed",0,0);
        String xml="<tv>"+programme("one","Old","20261203080000","20261203090000")+programme("one","Current","20261204080000","20261204090000")+"</tv>";
        assertEquals(1,epg.replace("feed",new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),START,START+HOUR,123));
        EpgMatch m=epg.match("iptv",key);assertNotNull(m);
        assertEquals("Current",epg.current(m,START).title);assertNull(epg.current(m,START-HOUR*24));
        assertEquals(123,epg.sources().get(0).updatedAt);
    }
    @Test public void protectedEndpointsAndIconsCascade()throws Exception{
        String key=channel("News","one");feed("feed",0,0);load("feed",guide("one","News","Title"));epg.bind("iptv",key,"feed","one",0);
        assertEquals("https://example.test/feed/secret",epg.sources().get(0).endpoint);
        assertEquals("https://example.test/secret-icon",epg.current(epg.match("iptv",key),START).icon);
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT endpoint FROM epg_sources",null)){
            assertTrue(c.moveToFirst());assertFalse(new String(c.getBlob(0),StandardCharsets.UTF_8).contains("/secret"));
        }
        epg.delete("feed");assertNull(epg.match("iptv",key));
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM epg_bindings",null)){assertTrue(c.moveToFirst());assertEquals(0,c.getInt(0));}
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM epg_programmes",null)){assertTrue(c.moveToFirst());assertEquals(0,c.getInt(0));}
    }
    @Test public void migrationFromV5PreservesCatalogue()throws Exception{
        String key=channel("News","one");
        SQLiteDatabase old=db.getWritableDatabase();
        old.execSQL("DROP TABLE epg_bindings");old.execSQL("DROP TABLE epg_names");old.execSQL("DROP TABLE epg_programmes");
        old.execSQL("DROP TABLE epg_channels");old.execSQL("DROP TABLE epg_sources");old.setVersion(5);
        db.close();db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());epg=db.epg();
        assertEquals(key,db.channels("iptv",true,false).get(0).key);
        feed("feed",0,0);load("feed",guide("one","News","New"));assertEquals("New",epg.current(epg.match("iptv",key),START).title);
    }
}
