package app.lunatv.player.playback;

import app.lunatv.player.model.Channel;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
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
public class TimeshiftServiceTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static TimeshiftLimits limits(){return new TimeshiftLimits(752,60000,376,0,2);}
    private static String list(String... names){String text="#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n";for(String name:names)text+="#EXTINF:2,\n"+name+"\n";return text;}
    private static MockResponse segment(){byte[] b=new byte[376];b[0]=b[188]=0x47;return new MockResponse().setBody(new Buffer().write(b));}
    private static Channel channel(MockWebServer server,String path){return new Channel("Demo",server.url(path).toString(),"","","");}
    private static void await(BooleanSupplier done)throws Exception{long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);while(!done.getAsBoolean()&&System.nanoTime()<until)Thread.sleep(10);assertTrue("Timed out waiting for time-shift state",done.getAsBoolean());}
    private static TimeshiftPlayback snapshot(TimeshiftService service,long token,long from)throws Exception{
        AtomicReference<TimeshiftPlayback> result=new AtomicReference<>();CountDownLatch ready=new CountDownLatch(1);
        service.snapshot(token,from,range->{result.set(range);ready.countDown();});assertTrue(ready.await(5,TimeUnit.SECONDS));assertNotNull(result.get());return result.get();
    }
    @Test public void changingChannelCancelsOldRequestAndRejectsOldSnapshot()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            long old=service.start(channel(server,"/old"),limits());assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));
            server.enqueue(new MockResponse().setBody(list("new.ts")));server.enqueue(segment());
            long current=service.start(channel(server,"/new"),limits());
            await(()->service.status().phase==TimeshiftService.Phase.RECORDING);assertEquals(current,service.status().token);assertEquals(2000,service.status().endMs);
            CountDownLatch done=new CountDownLatch(1);AtomicReference<TimeshiftPlayback> stale=new AtomicReference<>();
            service.snapshot(old,0,range->{stale.set(range);done.countDown();});assertTrue(done.await(5,TimeUnit.SECONDS));assertNull(stale.get());
        }
    }
    @Test public void controlsDoNotWaitForBlockedNetworkRefresh()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setBody(list("a.ts")));server.enqueue(segment());server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            long token=service.start(channel(server,"/live"),limits());assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));
            await(()->service.status().available());assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));
            TimeshiftPlayback range=snapshot(service,token,0);assertEquals(2000,range.durationMs);service.release(range);service.stop();
            assertEquals(TimeshiftService.Phase.STOPPED,service.status().phase);
        }
    }
    @Test public void snapshotQueuedForUiCannotEscapeStopAndLeavesNoSegments()throws Exception{
        File root=temp.newFolder();BlockingQueue<Runnable> callbacks=new LinkedBlockingQueue<>();
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(root,callbacks::add)){
            server.start();server.enqueue(new MockResponse().setBody(list("a.ts")));server.enqueue(segment());
            long token=service.start(channel(server,"/live"),limits());await(()->service.status().available());
            AtomicReference<TimeshiftPlayback> delivered=new AtomicReference<>();service.snapshot(token,0,delivered::set);
            Runnable callback=callbacks.poll(5,TimeUnit.SECONDS);assertNotNull(callback);service.stop();callback.run();assertNull(delivered.get());
            await(()->segmentFiles(root)==0);
        }
    }
    private static int segmentFiles(File root){int count=0;File[] folders=root.listFiles();if(folders!=null)for(File folder:folders){File[] files=folder.listFiles();if(files!=null)for(File file:files)if(file.getName().endsWith(".seg"))count++;}return count;}
    @Test public void fullBufferResumesAfterPlaybackReleasesOldRange()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setBody(list("a.ts","b.ts")));server.enqueue(segment());server.enqueue(segment());
            long token=service.start(channel(server,"/live"),limits());await(()->service.status().endMs==4000);
            TimeshiftPlayback held=snapshot(service,token,0);
            TimeshiftNavigation navigation=new TimeshiftNavigation();navigation.accept(navigation.request(1000,true),held.startMs,held.startMs+held.durationMs);navigation.ended();
            server.enqueue(new MockResponse().setBody(list("a.ts","b.ts","c.ts")));server.enqueue(segment());
            await(()->service.status().phase==TimeshiftService.Phase.FULL);assertEquals(4000,service.status().endMs);
            TimeshiftNavigation.Request trim=navigation.continuation(service.status().endMs,true);
            TimeshiftPlayback tail=snapshot(service,token,trim.positionMs-1);assertEquals(2000,tail.startMs);
            assertFalse(navigation.accept(trim,tail.startMs,tail.startMs+tail.durationMs).startPlayer);assertNull(navigation.continuation(4000,true));service.release(held);
            server.enqueue(new MockResponse().setBody(list("a.ts","b.ts","c.ts")));server.enqueue(segment());
            await(()->service.status().endMs==6000);assertEquals(TimeshiftService.Phase.RECORDING,service.status().phase);assertEquals(2000,service.status().startMs);
            TimeshiftNavigation.Request continuation=navigation.continuation(service.status().endMs,false);
            TimeshiftPlayback next=snapshot(service,token,0);TimeshiftNavigation.Decision ready=navigation.accept(continuation,next.startMs,next.startMs+next.durationMs);
            assertTrue(ready.startPlayer);assertTrue(ready.play);assertEquals(2000,ready.positionMs);service.release(tail);service.release(next);
        }
    }
    @Test public void temporaryServerFailureRecoversWithoutDiscardingBufferedVideo()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setBody(list("a.ts")));server.enqueue(segment());
            long token=service.start(channel(server,"/live"),limits());await(()->service.status().endMs==2000);
            server.enqueue(new MockResponse().setResponseCode(503));server.enqueue(new MockResponse().setBody(list("a.ts","b.ts")));server.enqueue(segment());
            await(()->service.status().phase==TimeshiftService.Phase.RETRYING);assertEquals(2000,service.status().endMs);
            TimeshiftPlayback held=snapshot(service,token,0);assertEquals(2000,held.durationMs);
            await(()->service.status().endMs==4000);assertEquals(token,service.status().token);assertEquals(TimeshiftService.Phase.RECORDING,service.status().phase);service.release(held);
        }
    }
    @Test public void stoppingDuringBackoffPreventsDelayedNetworkRequest()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setResponseCode(503));service.start(channel(server,"/live"),limits());
            assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));await(()->service.status().phase==TimeshiftService.Phase.RETRYING);service.stop();
            assertNull(server.takeRequest(1500,TimeUnit.MILLISECONDS));assertEquals(TimeshiftService.Phase.STOPPED,service.status().phase);assertEquals(0,service.status().endMs);
        }
    }
    @Test public void deniedAccessIsTerminalInsteadOfBeingRetried()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setResponseCode(403));service.start(channel(server,"/live"),limits());
            await(()->service.status().phase==TimeshiftService.Phase.ERROR);assertEquals(1,server.getRequestCount());assertFalse(service.status().available());
        }
    }

    private static ExecutorService executor(TimeshiftService service,String name)throws Exception{
        java.lang.reflect.Field field=TimeshiftService.class.getDeclaredField(name);field.setAccessible(true);
        return (ExecutorService)field.get(service);
    }
    @Test public void newTokenCannotReadOldBufferBeforeReplacementWorkerRuns()throws Exception{
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setBody(list("old.ts")));server.enqueue(segment());
            long old=service.start(channel(server,"/old"),limits());await(()->service.status().available());
            CountDownLatch blocked=new CountDownLatch(1),unblock=new CountDownLatch(1);
            executor(service,"worker").execute(()->{blocked.countDown();try{unblock.await(5,TimeUnit.SECONDS);}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
            try{
                assertTrue(blocked.await(5,TimeUnit.SECONDS));
                server.enqueue(new MockResponse().setBody(list("new.ts")));server.enqueue(segment());
                long next=service.start(channel(server,"/new"),limits());
                assertNotEquals(old,next);assertFalse(service.status().available());
                AtomicReference<TimeshiftPlayback> delivered=new AtomicReference<>();CountDownLatch done=new CountDownLatch(1);
                service.snapshot(next,0,range->{delivered.set(range);done.countDown();});
                assertTrue(done.await(5,TimeUnit.SECONDS));
                TimeshiftPlayback unexpected=delivered.get();if(unexpected!=null)service.release(unexpected);
                assertNull(unexpected);
                unblock.countDown();
                await(()->service.status().token==next&&service.status().available());
                TimeshiftPlayback fresh=snapshot(service,next,0);assertEquals(2000,fresh.durationMs);service.release(fresh);
            }finally{unblock.countDown();}
        }
    }
    @Test public void cleanupFailureFromUnrelatedRetiredBufferCannotPoisonCurrentSession()throws Exception{
        File retiredRoot=temp.newFolder();
        TimeshiftRing retired=new TimeshiftRing(retiredRoot,limits());
        byte[] bytes=new byte[376];retired.append(retired.generation(),new ByteArrayInputStream(bytes),376,0,2000);
        TimeshiftPlayback stale=new TimeshiftPlayback(retired,retired.generation());retired.close();
        File segment=new File(retiredRoot.listFiles()[0],"1.seg");
        assertTrue(segment.delete());assertTrue(segment.mkdir());File blocker=new File(segment,"block");assertTrue(blocker.createNewFile());
        try(MockWebServer server=new MockWebServer();TimeshiftService service=new TimeshiftService(temp.newFolder(),Runnable::run)){
            server.start();server.enqueue(new MockResponse().setBody(list("current.ts")));server.enqueue(segment());
            long token=service.start(channel(server,"/current"),limits());await(()->service.status().available());
            service.release(stale);executor(service,"controls").submit(()->{}).get(5,TimeUnit.SECONDS);
            assertEquals(token,service.status().token);assertEquals(TimeshiftService.Phase.RECORDING,service.status().phase);
            assertTrue(service.status().available());
            TimeshiftPlayback current=snapshot(service,token,0);service.release(current);
        }finally{assertTrue(blocker.delete());stale.close();retired.close();}
    }
}
