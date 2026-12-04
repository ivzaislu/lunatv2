package app.lunatv.player.data;

import android.content.Context;
import app.lunatv.player.model.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class HistoryStoreTest {
    private static final String NAME="history-test.db";
    private Context context;private ChannelDb db;private HistoryStore store;private SecretCipher cipher;
    @Before public void setup(){context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);cipher=SecretCipherTest.testCipher();db=new ChannelDb(context,NAME,cipher);store=db.history();}
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private IptvSource install(String id,int count){
        IptvSource source=new IptvSource(id,IptvSource.Type.M3U,id,"https://example.test/"+id,Collections.emptyMap());
        db.install(SourceConfiguration.defaults(source),playlist(count));return source;
    }
    private Playlist playlist(int count){
        List<Channel> channels=new ArrayList<>();
        for(int i=0;i<count;i++)channels.add(new Channel("Channel "+i,"https://example.test/live/"+i,"G","id"+i,""));
        return new Playlist(channels,Collections.emptyList(),Collections.emptyMap());
    }
    private String key(String source,int index){return db.channels(source,true,false).get(index).key;}
    @Test public void uniqueRecencyAndPersistenceAcrossRefreshAndReopen(){
        IptvSource source=install("a",2);String a=key("a",0),b=key("a",1);
        assertTrue(store.record("a",a,10));assertTrue(store.record("a",b,20));assertTrue(store.record("a",a,5));
        assertEquals(2,store.entries().size());assertEquals(a,store.entries().get(0).channelKey);
        db.replace(source,playlist(2));db.close();db=new ChannelDb(context,NAME,cipher);store=db.history();
        assertEquals(a,store.entries().get(0).channelKey);assertEquals(5,store.entries().get(0).viewedAt);
    }
    @Test public void capsHistoryAtOneHundredAndDeletesWithSource(){
        install("a",101);
        List<StoredChannel> rows=db.channels("a",true,false);
        for(int i=0;i<rows.size();i++)assertTrue(store.record("a",rows.get(i).key,i+1));
        assertEquals(100,store.entries().size());assertEquals(rows.get(100).key,store.entries().get(0).channelKey);
        assertEquals(rows.get(1).key,store.entries().get(99).channelKey);
        db.deleteSource("a");assertTrue(store.entries().isEmpty());
    }
    @Test public void hiddenDisabledAndUnknownCannotBeRecordedAndClearPreservesFavorites(){
        install("a",2);String a=key("a",0),b=key("a",1);
        db.setPreferences("a",a,new ChannelPreferences(true,false,null,null,null));
        db.setPreferences("a",b,new ChannelPreferences(false,true,null,null,null));
        assertTrue(store.record("a",a,1));assertFalse(store.record("a",b,2));
        assertFalse(store.record("a","unknown",3));db.setSourceEnabled("a",false);
        assertFalse(store.record("a",a,4));assertEquals(1,store.entries().size());
        store.clear();assertTrue(store.entries().isEmpty());db.setSourceEnabled("a",true);
        assertTrue(db.channels("a",false,true).get(0).preferences.favorite);
    }
    @Test public void migrationFromV7PreservesChannelsAndPreferences(){
        install("a",1);String key=key("a",0);db.setFavorite("a",key,true);
        db.getWritableDatabase().execSQL("DROP TABLE channel_history");db.getWritableDatabase().setVersion(7);
        db.close();db=new ChannelDb(context,NAME,cipher);store=db.history();
        assertTrue(store.entries().isEmpty());assertEquals(key,db.channels("a",false,true).get(0).key);
        assertTrue(store.record("a",key,1));assertEquals(1,store.entries().size());
    }
}
