package app.lunatv.player.data;
import android.content.*;
import app.lunatv.player.model.*;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class CatalogueReadTest {
    private ChannelDb db;private final AtomicInteger engines=new AtomicInteger(),reads=new AtomicInteger(),interruptAt=new AtomicInteger();private static final String NAME="catalogue-read-test.db";
    @Before public void setup(){Context context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,new SecretCipher(create->{if(!create&&reads.incrementAndGet()==interruptAt.get())Thread.currentThread().interrupt();return new SecretKeySpec(new byte[32],"AES");},()->{engines.incrementAndGet();return Cipher.getInstance("AES/GCM/NoPadding");}));}
    @After public void cleanup(){Thread.interrupted();db.close();RuntimeEnvironment.getApplication().deleteDatabase(NAME);}
    private void seed(int count){List<Channel> channels=new ArrayList<>();for(int i=0;i<count;i++)channels.add(new Channel("Channel "+i,"https://invalid.example/live/"+i,"Group "+(i%20),"epg-"+i,"https://invalid.example/logo/"+i,"id-"+i,""+(i+1),"append","/archive/{utc}",7,Collections.singletonMap("User-Agent","Synthetic"),Collections.singletonMap("custom","value-"+i)));IptvSource source=new IptvSource("a",IptvSource.Type.M3U,"Source","https://invalid.example/list",Collections.emptyMap());db.register(source);db.replace(source,new Playlist(channels,Collections.emptyList(),Collections.emptyMap()));engines.set(0);reads.set(0);}
    @Test public void thirteenThousandRowsKeepCompleteDataAndUseOneReadEngine(){seed(13000);List<StoredChannel> rows=db.channels(null,false,false);assertEquals(13000,rows.size());assertEquals(1,engines.get());assertEquals(13000,reads.get());for(int i=0;i<rows.size();i++){Channel c=rows.get(i).channel;assertEquals("Channel "+i,c.name);assertEquals("https://invalid.example/live/"+i,c.url);assertEquals("Group "+(i%20),c.group);assertEquals("epg-"+i,c.tvgId);assertEquals("https://invalid.example/logo/"+i,c.logo);assertEquals("id-"+i,c.providerId);assertEquals(""+(i+1),c.number);assertEquals("append",c.catchup);assertEquals("/archive/{utc}",c.catchupSource);assertEquals(7,c.catchupDays);assertEquals("Synthetic",c.headers.get("User-Agent"));assertEquals("value-"+i,c.attributes.get("custom"));}}
    @Test public void pagedAndSelectedReadsRetainPreferencesAndProtectedFields(){seed(3);List<StoredChannel> before=db.channels(null,false,false);StoredChannel target=before.get(1);db.setPreferences("a",target.key,new ChannelPreferences(true,false,"Mine","Local",-1));engines.set(0);StoredChannel paged=db.channelPage(1,0).get(0);assertEquals(1,engines.get());assertEquals(target.rowId,paged.rowId);assertEquals(target.key,paged.key);assertEquals("Mine",paged.displayChannel().name);assertEquals("Local",paged.displayChannel().group);assertEquals(target.channel.url,paged.channel.url);assertEquals(target.channel.attributes,paged.channel.attributes);StoredChannel selected=db.enabledChannel("a",target.key);assertEquals(paged.channel.logo,selected.channel.logo);assertEquals(paged.preferences.sortOrder,selected.preferences.sortOrder);}
    @Test public void swappedProtectedPayloadCannotReturnPartialCatalogue(){seed(2);List<StoredChannel> rows=db.channels(null,false,false);byte[][] blobs=new byte[2][];try(android.database.Cursor c=db.getReadableDatabase().rawQuery("SELECT protected_payload FROM channels ORDER BY provider_order",null)){for(int i=0;i<2;i++){assertTrue(c.moveToNext());blobs[i]=c.getBlob(0);}}ContentValues values=new ContentValues();values.put("protected_payload",blobs[1]);db.getWritableDatabase().update("channels",values,"id=?",new String[]{""+rows.get(0).rowId});assertThrows(SecretStorageException.class,()->db.channels(null,false,false));values.put("protected_payload",blobs[0]);db.getWritableDatabase().update("channels",values,"id=?",new String[]{""+rows.get(0).rowId});assertEquals(2,db.channels(null,false,false).size());}
    @Test public void interruptedCatalogueStopsWithoutReturningPartialRowsAndCanBeReadAgain(){seed(20);Thread.currentThread().interrupt();try{assertThrows(CancellationException.class,()->db.channels(null,false,false));assertEquals(0,engines.get());}finally{Thread.interrupted();}interruptAt.set(7);try{assertThrows(CancellationException.class,()->db.channels(null,false,false));assertTrue(Thread.currentThread().isInterrupted());assertEquals(7,reads.get());}finally{Thread.interrupted();interruptAt.set(0);}assertEquals(20,db.channels(null,false,false).size());}
}
