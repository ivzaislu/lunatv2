package app.lunatv.player.data;

import android.content.Context;
import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.EpgMatch;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.Buffer;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipEntry;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class EpgSyncTest {
    private static final String NAME="epg-sync-test.db";
    private static final long NOW=XmltvParser.dateMillis("20261204083000 +0000");
    private Context context;private ChannelDb db;private EpgStore store;private File cache;
    private List<Long> delays;
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);
        db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());store=db.epg();
        cache=new File(context.getCacheDir(),"sync-test");assertTrue(cache.isDirectory()||cache.mkdirs());
        delays=new ArrayList<>();
    }
    @After public void cleanup(){
        db.close();context.deleteDatabase(NAME);
        File[] files=cache.listFiles();if(files!=null)for(File f:files)f.delete();cache.delete();
    }
    private static String xml(String title){
        return "<tv><channel id='one'><display-name>One</display-name></channel><programme channel='one' start='20261204080000 +0000' stop='20261204090000 +0000'><title>"+title+"</title></programme></tv>";
    }
    private static byte[] gzip(String text)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(GZIPOutputStream gz=new GZIPOutputStream(out)){gz.write(text.getBytes(StandardCharsets.UTF_8));}
        return out.toByteArray();
    }
    private static byte[] zip(String text,boolean multiple)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(out)){
            zip.putNextEntry(new ZipEntry("guide.xml"));zip.write(text.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
            if(multiple){zip.putNextEntry(new ZipEntry("other.xml"));zip.write(text.getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
        }return out.toByteArray();
    }
    private EpgSource feed(MockWebServer server,String id,boolean enabled){
        EpgSource source=new EpgSource(id,id,server.url("/"+id+"?password=synthetic").toString(),enabled,0,0,0);
        store.register(source);return source;
    }
    private EpgSync sync(long limit){return new EpgSync(store,new EpgClient(new OkHttpClient(),limit),cache,delay->delays.add(delay));}
    private String current(String id){return store.current(new EpgMatch(id,"one",0,false),NOW).title;}
    private void clean(){assertEquals(0,cache.list().length);}
    @Test public void plainGzipAndZipAreImported()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody(xml("Plain")));
            server.enqueue(new MockResponse().setBody(new Buffer().write(gzip(xml("Gzip")))));
            server.enqueue(new MockResponse().setBody(new Buffer().write(zip(xml("Zip"),false))));
            server.start();EpgSource source=feed(server,"feed",true);EpgSync sync=sync(1024*1024);
            assertEquals(1,sync.refresh(source,NOW,2,7));assertEquals("Plain",current("feed"));
            assertEquals(1,sync.refresh(source,NOW+1,2,7));assertEquals("Gzip",current("feed"));
            assertEquals(1,sync.refresh(source,NOW+2,2,7));assertEquals("Zip",current("feed"));clean();
        }
    }
    @Test public void retriesTransientErrorsButNotAuthentication()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setResponseCode(503));
            server.enqueue(new MockResponse().setResponseCode(429));
            server.enqueue(new MockResponse().setBody(xml("New")));
            server.enqueue(new MockResponse().setResponseCode(401));server.start();
            EpgSource source=feed(server,"feed",true);EpgSync sync=sync(100000);
            sync.refresh(source,NOW,1,7);assertEquals(Arrays.asList(1000L,3000L),delays);
            SourceException error=assertThrows(SourceException.class,()->sync.refresh(source,NOW+1,1,7));
            assertEquals(SourceException.Kind.AUTHENTICATION,error.kind);assertEquals(4,server.getRequestCount());
            assertEquals("New",current("feed"));clean();
        }
    }
    @Test public void malformedAndMultipleEntryArchivesRollback()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody(xml("Old")));
            server.enqueue(new MockResponse().setBody(new Buffer().write(zip(xml("New"),true))));
            byte[] corrupt=gzip(xml("Damaged"));corrupt[corrupt.length-8]^=1;
            server.enqueue(new MockResponse().setBody(new Buffer().write(corrupt)));server.start();
            EpgSource source=feed(server,"feed",true);EpgSync sync=sync(100000);
            sync.refresh(source,NOW,1,7);
            assertEquals(SourceException.Kind.INVALID_RESPONSE,assertThrows(SourceException.class,()->sync.refresh(source,NOW+1,1,7)).kind);
            assertEquals(SourceException.Kind.INVALID_RESPONSE,assertThrows(SourceException.class,()->sync.refresh(source,NOW+2,1,7)).kind);
            assertEquals("Old",current("feed"));assertEquals(NOW,store.sources().get(0).updatedAt);
            assertEquals(0,delays.size());clean();
        }
    }
    @Test public void downloadLimitAndCrossOriginRedirect()throws Exception{
        try(MockWebServer server=new MockWebServer();MockWebServer other=new MockWebServer()){
            other.start();server.enqueue(new MockResponse().setBody(xml("Too large")));
            server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location",other.url("/secret").toString()));
            server.start();EpgSource source=feed(server,"feed",true);EpgSync sync=sync(16);
            assertEquals(SourceException.Kind.TOO_LARGE,assertThrows(SourceException.class,()->sync.refresh(source,NOW,1,7)).kind);
            assertEquals(SourceException.Kind.REDIRECT,assertThrows(SourceException.class,()->sync.refresh(source,NOW,1,7)).kind);
            assertEquals(0,other.getRequestCount());assertEquals(0,delays.size());clean();
        }
    }
    @Test public void duePassSkipsDisabledAndRecentFeeds()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody(xml("Current")));server.start();
            feed(server,"a",true);feed(server,"b",false);EpgSync sync=sync(100000);
            assertEquals(1,sync.refreshDue(NOW,12,1,7).size());
            assertTrue(sync.refreshDue(NOW+1,12,1,7).isEmpty());
            assertTrue(sync.refreshDue(NOW+86400000L,0,1,7).isEmpty());
            assertEquals(1,server.getRequestCount());clean();
        }
    }

    @Test public void brokenEncryptedEndpointAndHttpFailureDoNotStopHealthyFeed()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setResponseCode(401));
            server.enqueue(new MockResponse().setBody(xml("Healthy")));server.start();
            feed(server,"a-corrupt",true);feed(server,"b-denied",true);feed(server,"c-healthy",true);feed(server,"d-disabled",false);
            db.getWritableDatabase().execSQL("UPDATE epg_sources SET endpoint=? WHERE id=?",new Object[]{new byte[]{1,2,3},"a-corrupt"});
            List<EpgSync.Result> results=sync(100000).refreshAll(NOW,1,7);
            assertEquals(3,results.size());
            assertEquals("a-corrupt",results.get(0).feedId);assertEquals(SourceException.Kind.LOCAL_STORAGE,results.get(0).failure);
            assertEquals("b-denied",results.get(1).feedId);assertEquals(SourceException.Kind.AUTHENTICATION,results.get(1).failure);
            assertEquals("c-healthy",results.get(2).feedId);assertNull(results.get(2).failure);assertEquals(1,results.get(2).programmes);
            assertEquals("Healthy",current("c-healthy"));assertEquals(2,server.getRequestCount());clean();
        }
    }
    @Test public void failedFeedPreservesOwnCachedProgrammesAndLaterFeedUpdates()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody(xml("Old")));
            server.enqueue(new MockResponse().setResponseCode(404));
            server.enqueue(new MockResponse().setBody(xml("New")));server.start();
            EpgSource first=feed(server,"a",true);feed(server,"b",true);EpgSync sync=sync(100000);
            sync.refresh(first,NOW,1,7);
            List<EpgSync.Result> results=sync.refreshAll(NOW+1,1,7);
            assertEquals(2,results.size());assertEquals(SourceException.Kind.HTTP,results.get(0).failure);assertNull(results.get(1).failure);
            assertEquals("Old",current("a"));assertEquals("New",current("b"));assertEquals(NOW,store.source("a").updatedAt);
            assertEquals(NOW+1,store.source("b").updatedAt);clean();
        }
    }

    @Test public void sameOriginRedirectToGzipWithStandardDoctypeImportsGuide()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location","/guide.xml.gz"));
            server.enqueue(new MockResponse().setBody(new Buffer().write(gzip("<?xml version='1.0' encoding='UTF-8'?><!DOCTYPE tv SYSTEM 'xmltv.dtd'>"+xml("Redirected")))));
            server.start();EpgSource source=feed(server,"feed",true);
            assertEquals(1,sync(100000).refresh(source,NOW,1,7));assertEquals("Redirected",current("feed"));
            assertEquals(2,server.getRequestCount());
            assertEquals("/feed",server.takeRequest().getRequestUrl().encodedPath());
            assertEquals("/guide.xml.gz",server.takeRequest().getPath());
            clean();
        }
    }
}
