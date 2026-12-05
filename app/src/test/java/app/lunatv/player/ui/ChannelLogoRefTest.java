package app.lunatv.player.ui;
import app.lunatv.player.data.ChannelLogoRef;
import android.os.Looper;
import java.time.Duration;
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
@LooperMode(LooperMode.Mode.PAUSED)
public class ChannelLogoRefTest {
    private static final String REV="01000102030405060708090A0B";
    @Test public void tokenEscapesIdentityAndRejectsOtherSchemesAndMalformedRevision(){String token=ChannelLogoRef.create("source/a","key?x#z",REV);ChannelLogoRef ref=ChannelLogoRef.parse(token);assertNotNull(ref);assertEquals("source/a",ref.source);assertEquals("key?x#z",ref.key);assertEquals(REV,ref.revision);for(String invalid:Arrays.asList("https://channel/a/b/"+REV,"lunatv-logo://other/a/b/"+REV,"lunatv-logo://channel/a/b/01",token+"?url=https://invalid.example",token+"#fragment"))assertNull(ChannelLogoRef.parse(invalid));assertEquals("",ChannelLogoRef.create("a","b","bad"));}
    @Test public void visibleTokensRemainBoundedAndOffscreenRowsAreNotRequested(){List<String> tokens=new ArrayList<>();for(int i=0;i<100;i++)tokens.add(ChannelLogoRef.create("a","key"+i,REV));Set<String> wanted=VisibleArtwork.wanted(tokens,40,100);assertEquals(24,wanted.size());assertTrue(wanted.contains(tokens.get(40)));assertFalse(wanted.contains(tokens.get(39)));assertFalse(wanted.contains(tokens.get(64)));}
    @Test public void cancelledLogoResolutionCannotStartHttpOrPublishLateResult()throws Exception{
        try(okhttp3.mockwebserver.MockWebServer server=new okhttp3.mockwebserver.MockWebServer()){server.start();
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),done=new CountDownLatch(1);AtomicInteger renders=new AtomicInteger();ProgrammeArtwork loader=new ProgrammeArtwork(bitmap->{if(bitmap!=null)renders.incrementAndGet();},64,value->{entered.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException ignored){}finally{done.countDown();}return server.url("/never").toString();});
        loader.show(ChannelLogoRef.create("a","key",REV));Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));assertTrue(entered.await(5,TimeUnit.SECONDS));loader.clear();release.countDown();assertTrue(done.await(5,TimeUnit.SECONDS));Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,renders.get());assertNull(server.takeRequest(200,TimeUnit.MILLISECONDS));}
    }
}
