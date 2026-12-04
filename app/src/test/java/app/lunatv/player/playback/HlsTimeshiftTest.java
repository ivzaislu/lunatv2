package app.lunatv.player.playback;

import androidx.media3.common.C;
import androidx.media3.datasource.*;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class HlsTimeshiftTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private TimeshiftLimits limits(){return new TimeshiftLimits(376*4,60000,376,0,4);}
    private static byte[] ts(){byte[] bytes=new byte[376];bytes[0]=bytes[188]=0x47;return bytes;}
    private static MockResponse segment(){return new MockResponse().setBody(new Buffer().write(ts()));}
    private static String list(long sequence,String... urls){
        StringBuilder text=new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:"+sequence+"\n");
        for(String url:urls)text.append("#EXTINF:2,\n").append(url).append('\n');return text.toString();
    }
    private static String read(DataSource source,Uri uri)throws Exception{
        source.open(new DataSpec(uri));try{ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] b=new byte[128];int n;while((n=source.read(b,0,b.length))!=C.RESULT_END_OF_INPUT)data.write(b,0,n);return data.toString("UTF-8");}finally{source.close();}
    }
    @Test public void capturesOnceReplaysOfflineAndKeepsSnapshotAcrossReset()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();server.enqueue(new MockResponse().setBody(list(10,"a.ts","b.ts")));server.enqueue(segment());server.enqueue(segment());
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live.m3u8").toString(),Collections.singletonMap("Authorization","synthetic"))){
                assertEquals(2,capture.refresh());assertEquals(3,server.getRequestCount());
                assertEquals("synthetic",server.takeRequest().getHeader("Authorization"));server.takeRequest();server.takeRequest();
                server.enqueue(new MockResponse().setBody(list(10,"a.ts","b.ts")));assertEquals(0,capture.refresh());assertEquals(4,server.getRequestCount());
                try(TimeshiftPlayback playback=new TimeshiftPlayback(ring,ring.generation())){
                    assertEquals(4000,playback.durationMs);String manifest=read(playback.factory().createDataSource(),playback.uri());
                    assertTrue(manifest.contains("#EXT-X-ENDLIST"));assertFalse(manifest.contains("http"));assertFalse(manifest.contains("synthetic"));
                    String segmentUrl=Arrays.stream(manifest.split("\n")).filter(x->x.endsWith("0.ts")).findFirst().get();
                    ring.reset();assertEquals(752,ring.bytes());
                    DataSource local=playback.factory().createDataSource();
                    assertEquals(5,local.open(new DataSpec.Builder().setUri(segmentUrl).setPosition(188).setLength(5).build()));
                    byte[] data=new byte[8];assertEquals(5,local.read(data,0,8));assertEquals(0x47,data[0]);assertEquals(C.RESULT_END_OF_INPUT,local.read(data,0,8));
                    playback.close();assertEquals(376,ring.bytes());local.close();assertEquals(0,ring.bytes());
                    assertThrows(IOException.class,()->local.open(new DataSpec(playback.uri())));
                }
                assertThrows(IOException.class,capture::refresh);
            }
        }
    }
    @Test public void crossOriginStripsCredentialsAndRejectsWindowGap()throws Exception{
        try(MockWebServer server=new MockWebServer();MockWebServer cdn=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();cdn.start();server.enqueue(new MockResponse().setBody(list(1,cdn.url("/a.ts").toString())));cdn.enqueue(segment());
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live").toString(),Collections.singletonMap("Authorization","synthetic"))){
                assertEquals(1,capture.refresh());assertNull(cdn.takeRequest().getHeader("Authorization"));
                server.enqueue(new MockResponse().setBody(list(3,"b.ts")));assertThrows(IOException.class,capture::refresh);assertEquals(1,ring.snapshot().size());assertEquals(1,cdn.getRequestCount());
            }
        }
    }
    @Test public void invalidTsNeverPublishesAndCanRetrySameSequence()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(new MockResponse().setBody(new Buffer().write(new byte[376])));
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live").toString(),Collections.emptyMap())){
                assertThrows(IOException.class,capture::refresh);assertTrue(ring.snapshot().isEmpty());assertEquals(0,ring.bytes());
                server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(segment());assertEquals(1,capture.refresh());
            }
        }
    }
    @Test public void startsNearLiveThenAppendsOnlyNewSegmentsAndRejectsRewrite()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();server.enqueue(new MockResponse().setBody(list(20,"old.ts","a.ts","b.ts","c.ts")));
            server.enqueue(segment());server.enqueue(segment());server.enqueue(segment());
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live").toString(),Collections.emptyMap())){
                assertEquals(3,capture.refresh());server.takeRequest();assertEquals("/a.ts",server.takeRequest().getPath());server.takeRequest();server.takeRequest();
                server.enqueue(new MockResponse().setBody(list(22,"b.ts","c.ts","d.ts")));server.enqueue(segment());assertEquals(1,capture.refresh());
                assertEquals(8000,ring.snapshot().get(3).endMs);
                server.enqueue(new MockResponse().setBody(list(23,"c.ts","different.ts")));assertThrows(IOException.class,capture::refresh);
                assertEquals(4,ring.snapshot().size());
            }
        }
    }
    @Test public void shortUnknownLengthAndOversizedSegmentsAreNotPublished()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live").toString(),Collections.emptyMap())){
                server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(new MockResponse().setChunkedBody(new Buffer().write(ts(),0,375),188));
                assertThrows(IOException.class,capture::refresh);assertEquals(0,ring.bytes());
                server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(new MockResponse().setBody(new Buffer().write(new byte[752])));
                assertThrows(IOException.class,capture::refresh);assertEquals(0,ring.bytes());
                server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(new MockResponse().setBody(new Buffer().write(ts(),0,188)).setHeader("Content-Length","376").setSocketPolicy(SocketPolicy.DISCONNECT_AT_END));
                assertThrows(IOException.class,capture::refresh);assertTrue(ring.snapshot().isEmpty());
            }
        }
    }
    @Test public void rejectsEncryptedNestedMasterAndRedirectWithoutFollowing()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live").toString(),Collections.emptyMap())){
                server.enqueue(new MockResponse().setBody(list(0,"a.ts").replace("#EXTINF:","#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:")));
                assertThrows(IOException.class,capture::refresh);
                String nested="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=200000\nvariant.m3u8\n";
                server.enqueue(new MockResponse().setBody(nested));server.enqueue(new MockResponse().setBody(nested));assertThrows(IOException.class,capture::refresh);
                server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location","/secret"));assertThrows(IOException.class,capture::refresh);
                assertEquals(4,server.getRequestCount());assertTrue(ring.snapshot().isEmpty());
            }
        }
    }
    @Test public void masterChoosesLowestMuxedVariantAndResolvesRelativeSegments()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();server.enqueue(new MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000\nhigh/list.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=100000\nlow/list.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1000,AUDIO=\"external\"\nseparate.m3u8\n"));
            server.enqueue(new MockResponse().setBody(list(0,"clip.ts")));server.enqueue(segment());
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/root.m3u8").toString(),Collections.singletonMap("Authorization","synthetic"))){
                assertEquals(1,capture.refresh());assertEquals("/root.m3u8",server.takeRequest().getPath());
                RecordedRequest variant=server.takeRequest();assertEquals("/low/list.m3u8",variant.getPath());assertEquals("synthetic",variant.getHeader("Authorization"));
                assertEquals("/low/clip.ts",server.takeRequest().getPath());
                server.enqueue(new MockResponse().setBody(list(0,"clip.ts")));assertEquals(0,capture.refresh());assertEquals("/low/list.m3u8",server.takeRequest().getPath());assertEquals(4,server.getRequestCount());
            }
        }
    }
    @Test public void masterOnCdnNeverReceivesSourceCredentials()throws Exception{
        try(MockWebServer root=new MockWebServer();MockWebServer cdn=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            root.start();cdn.start();root.enqueue(new MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100000\n"+cdn.url("/video/list.m3u8")+"\n"));
            cdn.enqueue(new MockResponse().setBody(list(0,"clip.ts")));cdn.enqueue(segment());
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),root.url("/root").toString(),Collections.singletonMap("Cookie","synthetic"))){
                assertEquals(1,capture.refresh());assertEquals("synthetic",root.takeRequest().getHeader("Cookie"));
                assertNull(cdn.takeRequest().getHeader("Cookie"));RecordedRequest clip=cdn.takeRequest();assertEquals("/video/clip.ts",clip.getPath());assertNull(clip.getHeader("Cookie"));
            }
        }
    }
    @Test public void masterRejectsSeparateAudioAndCredentialBearingVariantUrls()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();server.enqueue(new MockResponse().setBody("#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Audio\",URI=\"audio.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=100000,AUDIO=\"a\"\nvideo.m3u8\n"));
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/root").toString(),Collections.emptyMap())){
                assertThrows(IOException.class,capture::refresh);assertEquals(1,server.getRequestCount());
                server.enqueue(new MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100000\nhttp://u:synthetic@example.test/private.m3u8\n"));
                IOException invalid=assertThrows(IOException.class,capture::refresh);assertFalse(invalid.toString().contains("synthetic"));assertEquals(2,server.getRequestCount());assertTrue(ring.snapshot().isEmpty());
            }
        }
    }
    @Test public void chunkedTsIsBoundedWithoutReservingMaximumSegmentSize()throws Exception{
        TimeshiftLimits large=new TimeshiftLimits(1504,60000,1504,0,4);
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),large)){
            server.start();server.enqueue(new MockResponse().setBody(list(0,"a.ts","b.ts")));
            server.enqueue(new MockResponse().setChunkedBody(new Buffer().write(ts()),37));server.enqueue(new MockResponse().setChunkedBody(new Buffer().write(ts()),51));
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,large,server.url("/live").toString(),Collections.emptyMap())){
                assertEquals(2,capture.refresh());assertEquals(752,ring.bytes());assertEquals(4000,ring.snapshot().get(1).endMs);
            }
        }
    }
    @Test public void oversizedChunkedBodyIsRemovedAndSameSequenceCanBeRetried()throws Exception{
        TimeshiftLimits small=new TimeshiftLimits(752,60000,376,0,2);
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),small)){
            server.start();server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(new MockResponse().setChunkedBody(new Buffer().write(ts()).write(ts()),37));
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,small,server.url("/live").toString(),Collections.emptyMap())){
                assertThrows(IOException.class,capture::refresh);assertEquals(0,ring.bytes());assertTrue(ring.snapshot().isEmpty());
                server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(segment());assertEquals(1,capture.refresh());assertEquals(0,ring.snapshot().get(0).startMs);
            }
        }
    }
    @Test public void requestFailuresClassifyOnlyTransientStatusAndHideUrl()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/private?key=synthetic").toString(),Collections.emptyMap())){
                server.enqueue(new MockResponse().setResponseCode(503));HlsTimeshiftCapture.RequestFailure temporary=assertThrows(HlsTimeshiftCapture.RequestFailure.class,capture::refresh);assertTrue(temporary.retryable);assertFalse(temporary.toString().contains("synthetic"));assertNull(temporary.getCause());
                server.enqueue(new MockResponse().setResponseCode(403));assertFalse(assertThrows(HlsTimeshiftCapture.RequestFailure.class,capture::refresh).retryable);
            }
        }
    }
    @Test public void partialNetworkBodyRetriesWithoutPublishingTruncatedSegment()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(segment().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY));
            try(HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live").toString(),Collections.emptyMap())){
                assertTrue(assertThrows(HlsTimeshiftCapture.RequestFailure.class,capture::refresh).retryable);assertTrue(ring.snapshot().isEmpty());assertEquals(0,ring.bytes());
                server.enqueue(new MockResponse().setBody(list(0,"a.ts")));server.enqueue(segment());assertEquals(1,capture.refresh());assertEquals(0,ring.snapshot().get(0).startMs);
            }
        }
    }
    @Test public void closeCancelsBlockedRequestAndPreventsPublication()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),limits())){
            server.start();server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            HlsTimeshiftCapture capture=new HlsTimeshiftCapture(ring,limits(),server.url("/live").toString(),Collections.emptyMap());
            AtomicReference<Throwable> failure=new AtomicReference<>();Thread worker=new Thread(()->{try{capture.refresh();}catch(Throwable ex){failure.set(ex);}});worker.start();
            try{assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));capture.close();worker.join(5000);assertFalse(worker.isAlive());assertTrue(failure.get() instanceof IOException);assertTrue(ring.snapshot().isEmpty());}
            finally{capture.close();worker.join(5000);}
        }
    }
    @Test public void snapshotPinsBudgetRejectsForeignUrisAndInvalidRanges()throws Exception{
        TimeshiftLimits small=new TimeshiftLimits(752,4000,376,0,2);
        try(TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),small)){
            ring.append(ring.generation(),new ByteArrayInputStream(ts()),376,0,2000);
            ring.append(ring.generation(),new ByteArrayInputStream(ts()),376,2000,4000);
            try(TimeshiftPlayback playback=new TimeshiftPlayback(ring,ring.generation())){
                assertThrows(IOException.class,()->ring.append(ring.generation(),new ByteArrayInputStream(ts()),376,4000,6000));assertEquals(752,ring.bytes());
                DataSource source=playback.factory().createDataSource();assertThrows(IOException.class,()->source.open(new DataSpec(Uri.parse("https://example.test/a.ts"))));
                assertThrows(IOException.class,()->source.open(new DataSpec.Builder().setUri(playback.uri()).setPosition(999999).build()));
                assertTrue(read(source,playback.uri()).contains("#EXTM3U"));
            }
            ring.append(ring.generation(),new ByteArrayInputStream(ts()),376,4000,6000);assertEquals(2000,ring.snapshot().get(0).startMs);
        }
    }
}
