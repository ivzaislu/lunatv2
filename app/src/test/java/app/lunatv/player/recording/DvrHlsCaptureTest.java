package app.lunatv.player.recording;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import okhttp3.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class DvrHlsCaptureTest {
    private static InputStream text(String value){return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));}
    private static String list(long sequence,String... urls){StringBuilder s=new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:"+sequence+"\n");for(String url:urls)s.append("#EXTINF:2,\n").append(url).append('\n');return s.toString();}
    private static final class Sink implements DvrHlsCapture.Sink {
        final Map<String,byte[]> responses=new HashMap<>();final List<String> requests=new ArrayList<>();int bytes;boolean pending;
        public Response get(HttpUrl url)throws IOException{requests.add(url.toString());byte[] body=responses.get(url.toString());if(body==null)throw new IOException();return new Response.Builder().request(new Request.Builder().url(url).build()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(ResponseBody.create(null,body)).build();}
        public void check(){}public void segmentStarted(){pending=true;}public void append(byte[] value){bytes+=value.length;pending=false;}
        void put(String path,String value){responses.put("https://example.test/"+path,value.getBytes(StandardCharsets.UTF_8));}
        void ts(String path){responses.put("https://example.test/"+path,DvrFilesTest.packets(2));}
    }
    private DvrHlsCapture capture(Sink sink){return new DvrHlsCapture(HttpUrl.get("https://example.test/live"),sink);}
    @Test public void startsAtLatestCompleteAndAppendsEachSequenceOnce()throws Exception{
        Sink sink=new Sink();sink.ts("b.ts");DvrHlsCapture capture=capture(sink);String initial=list(10,"a.ts","b.ts");
        assertEquals(1,capture.begin(text(initial)).added);assertEquals(376,sink.bytes);assertFalse(sink.requests.toString().contains("/a.ts"));
        sink.put("live",initial);assertEquals(0,capture.refresh().added);assertEquals(376,sink.bytes);
        sink.ts("c.ts");sink.put("live",list(11,"b.ts","c.ts"));assertEquals(1,capture.refresh().added);assertEquals(752,sink.bytes);
    }
    @Test public void pinsLowestMuxedMasterVariantAndRejectsCredentialUrls()throws Exception{
        Sink sink=new Sink();sink.put("low",list(0,"a.ts"));sink.ts("a.ts");String master="#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\nhigh\n#EXT-X-STREAM-INF:BANDWIDTH=1000000\nlow\n";
        assertEquals(1,capture(sink).begin(text(master)).added);assertFalse(sink.requests.toString().contains("/high"));
        assertThrows(TransportPackets.Unsupported.class,()->capture(new Sink()).begin(text(list(0,"https://user:pass@example.test/a.ts"))));
    }
    @Test public void gapRewriteAndDiscontinuityNeverAppendAnotherSegment()throws Exception{
        for(String changed:new String[]{list(3,"b.ts"),list(0,"rewritten.ts"),"#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-DISCONTINUITY-SEQUENCE:1\n#EXTINF:2,\na.ts\n"}){
            Sink sink=new Sink();sink.ts("a.ts");DvrHlsCapture capture=capture(sink);capture.begin(text(list(0,"a.ts")));sink.put("live",changed);
            assertThrows(DvrHlsCapture.Incomplete.class,capture::refresh);assertEquals(376,sink.bytes);
        }
    }
    @Test public void unsupportedLayoutsFailBeforeSegmentRequest()throws Exception{
        for(String tag:new String[]{"#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n","#EXT-X-MAP:URI=\"init.mp4\"\n","#EXT-X-BYTERANGE:376@0\n","#EXT-X-GAP\n","#EXT-X-DISCONTINUITY\n"}){
            Sink sink=new Sink();String playlist="#EXTM3U\n#EXT-X-TARGETDURATION:2\n"+tag+"#EXTINF:2,\na.ts\n";
            assertThrows(TransportPackets.Unsupported.class,()->capture(sink).begin(text(playlist)));assertTrue(sink.requests.isEmpty());
        }
    }
    @Test public void badTransportAndOversizedManifestNeverAppend()throws Exception{
        Sink sink=new Sink();sink.responses.put("https://example.test/a.ts",new byte[376]);assertThrows(TransportPackets.Unsupported.class,()->capture(sink).begin(text(list(0,"a.ts"))));assertEquals(0,sink.bytes);
        assertThrows(TransportPackets.Unsupported.class,()->capture(new Sink()).begin(new ByteArrayInputStream(new byte[DvrHlsCapture.PLAYLIST_BYTES+1])));
    }
    @Test public void endListIsReportedWithoutInventingRecordingCompletion()throws Exception{
        Sink sink=new Sink();sink.ts("a.ts");DvrHlsCapture.Result result=capture(sink).begin(text(list(0,"a.ts")+"#EXT-X-ENDLIST\n"));assertTrue(result.ended);assertEquals(376,sink.bytes);
    }
}
