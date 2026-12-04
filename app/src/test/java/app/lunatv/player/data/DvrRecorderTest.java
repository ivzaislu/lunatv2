package app.lunatv.player.data;
import android.content.Context;
import app.lunatv.player.model.*;
import app.lunatv.player.recording.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.*;
import okio.Buffer;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class DvrRecorderTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static final long NOW=1700000000000L;private static final String NAME="dvr-recorder-test.db";
    private ChannelDb db;private DvrService jobs;private DvrSettings settings;private DvrFiles files;private File root;private DvrRecorder recorder;private MockWebServer server;private SourceConfiguration config;private String key;
    private final AtomicLong elapsed=new AtomicLong(),wallOffset=new AtomicLong();
    private final DvrRecorder.Clock clock=new DvrRecorder.Clock(){public long wallMs(){return NOW+elapsed.get()+wallOffset.get();}public long elapsedMs(){return elapsed.get();}};
    @Before public void setup()throws Exception{
        Context context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());
        context.getSharedPreferences(NAME,0).edit().clear().commit();settings=new DvrSettings(context.getSharedPreferences(NAME,0));settings.setEnabled(true);jobs=db.dvr(settings);root=temp.newFolder();files=new DvrFiles(root,()->10000000,()->0);
        server=new MockWebServer();server.start();config=SourceConfiguration.defaults(new IptvSource("source",IptvSource.Type.M3U,"Demo",server.url("/list").toString(),Collections.emptyMap()));
        Channel channel=new Channel("Synthetic",server.url("/live.ts").toString(),"","","","provider","","","",0,Collections.singletonMap("Authorization","synthetic-test"),Collections.emptyMap());
        db.install(config,new Playlist(Collections.singletonList(channel),Collections.emptyList(),Collections.emptyMap()));key=db.channels(null,false,false).get(0).key;
    }
    @After public void cleanup()throws Exception{if(recorder!=null){recorder.close();assertTrue(recorder.awaitStopped(5000));}server.close();db.close();RuntimeEnvironment.getApplication().deleteDatabase(NAME);}
    private DvrRecorder recorder(){return recorder=new DvrRecorder(jobs,new SourceService(db),files,clock);}
    private DvrJob plan(long duration)throws Exception{return jobs.schedule(config,key,"Synthetic programme",NOW,NOW+duration,NOW);}
    private static byte[] packets(int n){return DvrFilesTest.packets(n);}
    private static void await(BooleanSupplier done)throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(!done.getAsBoolean()&&System.nanoTime()<end)Thread.sleep(10);assertTrue(done.getAsBoolean());}
    private String networkFailure(){try{java.lang.reflect.Field field=DvrRecorder.class.getDeclaredField("networkFailure");field.setAccessible(true);return String.valueOf(field.get(recorder));}catch(Exception error){throw new AssertionError(error);}}
    private MockResponse heldBody(){return new MockResponse().setBody(new Buffer().write(packets(2))).setHeader("Content-Length","1000000");}
    @Test public void scheduledCaptureOpensOfflineResumesAndDeletesAfterReaderCloses()throws Exception{
        DvrJob job=jobs.schedule(config,key,"Planned",NOW+1000,NOW+3000,NOW);recorder();
        java.util.concurrent.atomic.AtomicReference<Future<DvrJob>> work=new java.util.concurrent.atomic.AtomicReference<>();
        DvrSchedule schedule=new DvrSchedule(jobs,new DvrSchedule.Platform(){
            public boolean ready(){return true;}public void cancel(){}public void arm(DvrJob row,long when){assertEquals(job.id,row.id);}
            public boolean start(String id){work.set(recorder.enqueue(id));return true;}
        });
        schedule.refresh(NOW,false);assertNull(work.get());server.enqueue(heldBody());elapsed.set(1000);schedule.fire(job.id,job.revision,NOW+1000);
        await(()->new File(root,job.id+".part").length()==376);elapsed.set(3000);assertEquals(DvrJob.State.COMPLETED,work.get().get(5,TimeUnit.SECONDS).state);
        DvrLibrary library=new DvrLibrary(jobs,files);assertTrue(jobs.savePlayback(job.id,1000,2000,false));db.deleteSource(config.source.id);
        DvrLibrary.Open opened=library.open(job.id);assertEquals(1000,opened.progress.positionMs);
        androidx.media3.datasource.DataSource reader=opened.playback.factory().createDataSource();assertEquals(376,reader.open(new androidx.media3.datasource.DataSpec(opened.playback.uri())));
        opened.close();assertThrows(DvrFiles.Busy.class,()->library.delete(job.id));byte[] bytes=new byte[376];assertEquals(376,reader.read(bytes,0,bytes.length));assertArrayEquals(packets(2),bytes);reader.close();
        assertTrue(library.delete(job.id));assertNull(jobs.get(job.id));assertFalse(jobs.savePlayback(job.id,1500,2000,false));assertFalse(new File(root,job.id+".ts").exists());assertEquals(1,server.getRequestCount());
    }
    @Test public void delayedCancellationCannotDeliverInterruptToNextWriter()throws Exception{
        DvrJob first=plan(2000);server.enqueue(heldBody());Future<DvrJob> old=recorder().enqueue(first.id);await(()->new File(root,first.id+".part").length()==376);assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));
        java.lang.reflect.Field running=DvrRecorder.class.getDeclaredField("running");running.setAccessible(true);Object run=running.get(recorder);
        java.lang.reflect.Field call=run.getClass().getDeclaredField("call");call.setAccessible(true);okhttp3.Call original=(okhttp3.Call)call.get(run);
        CountDownLatch cancelled=new CountDownLatch(1),release=new CountDownLatch(1);
        call.set(run,new okhttp3.Call(){
            public okhttp3.Request request(){return original.request();}public okhttp3.Response execute()throws IOException{return original.execute();}
            public void enqueue(okhttp3.Callback callback){original.enqueue(callback);}public boolean isExecuted(){return original.isExecuted();}public boolean isCanceled(){return original.isCanceled();}
            public okio.Timeout timeout(){return original.timeout();}public okhttp3.Call clone(){return original.clone();}
            public void cancel(){original.cancel();cancelled.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException stopped){Thread.currentThread().interrupt();}}
        });
        jobs.cancel(first.id,NOW+1);assertTrue(cancelled.await(5,TimeUnit.SECONDS));DvrJob second=plan(2000);server.enqueue(heldBody());Future<DvrJob> next=recorder.enqueue(second.id);
        try{assertThrows(TimeoutException.class,()->old.get(200,TimeUnit.MILLISECONDS));assertEquals(1,server.getRequestCount());}finally{release.countDown();}
        assertEquals(DvrJob.State.CANCELLED,old.get(5,TimeUnit.SECONDS).state);await(()->{if(next.isDone())try{DvrJob early=next.get();fail("Next writer ended before data: "+(early==null?"null":early.state+"/"+early.reason+" "+networkFailure()));}catch(Exception error){throw new AssertionError(error);}return new File(root,second.id+".part").length()==376;});elapsed.set(2000);
        assertEquals(DvrJob.State.COMPLETED,next.get(5,TimeUnit.SECONDS).state);
    }
    private static String hls(String... paths){StringBuilder s=new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n");for(String path:paths)s.append("#EXTINF:2,\n").append(path).append('\n');return s.toString();}
    @Test public void hlsCompletesAtDeadlineAndNeverForwardsCredentialsToCdn()throws Exception{
        try(MockWebServer cdn=new MockWebServer()){
            cdn.start();DvrJob job=plan(2000);server.enqueue(new MockResponse().setBody(hls(cdn.url("/a.ts").toString())));cdn.enqueue(new MockResponse().setBody(new Buffer().write(packets(2))));
            Future<DvrJob> task=recorder().enqueue(job.id);await(()->new File(root,job.id+".part").length()==376);elapsed.set(2000);
            DvrJob result=task.get(5,TimeUnit.SECONDS);assertEquals(DvrJob.State.COMPLETED,result.state);assertEquals(376,result.bytesWritten);
            assertEquals("synthetic-test",server.takeRequest().getHeader("Authorization"));assertNull(cdn.takeRequest().getHeader("Authorization"));assertEquals(1,cdn.getRequestCount());
        }
    }
    @Test public void hlsEndListBeforeDeadlineRemainsIncomplete()throws Exception{
        DvrJob job=plan(10000);server.enqueue(new MockResponse().setBody(hls("a.ts")+"#EXT-X-ENDLIST\n"));server.enqueue(new MockResponse().setBody(new Buffer().write(packets(2))));
        DvrJob result=recorder().enqueue(job.id).get(5,TimeUnit.SECONDS);assertEquals(DvrJob.Reason.INCOMPLETE,result.reason);assertEquals(376,result.bytesWritten);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void hlsDeadlineDuringNextSegmentCannotPublishPreviousTailAsComplete()throws Exception{
        DvrJob job=plan(4000);server.enqueue(new MockResponse().setBody(hls("a.ts")));server.enqueue(new MockResponse().setBody(new Buffer().write(packets(2))));
        server.enqueue(new MockResponse().setBody(hls("a.ts","b.ts")));server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        Future<DvrJob> task=recorder().enqueue(job.id);for(int i=0;i<4;i++)assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));elapsed.set(4000);
        DvrJob result=task.get(5,TimeUnit.SECONDS);assertEquals(DvrJob.Reason.INCOMPLETE,result.reason);assertEquals(376,result.bytesWritten);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void hlsCancellationDuringSegmentLeavesNoReadyFile()throws Exception{
        DvrJob job=plan(10000);server.enqueue(new MockResponse().setBody(hls("a.ts")));server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        Future<DvrJob> task=recorder().enqueue(job.id);assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));recorder.stop(job.id);
        assertEquals(DvrJob.State.CANCELLED,task.get(5,TimeUnit.SECONDS).state);assertEquals(0,jobs.get(job.id).bytesWritten);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void systemStopInterruptsBlockedReadWithoutPublishing()throws Exception{
        DvrJob job=plan(2000);server.enqueue(heldBody());Future<DvrJob> task=recorder().enqueue(job.id);await(()->new File(root,job.id+".part").length()==376);
        recorder.stopForSystem(job.id);DvrJob result=task.get(5,TimeUnit.SECONDS);
        assertEquals(DvrJob.State.INTERRUPTED,result.state);assertEquals(DvrJob.Reason.SYSTEM_RESTRICTED,result.reason);
        assertEquals(376,result.bytesWritten);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void systemStopBeforeQueueExecutionPreventsNetworkStart()throws Exception{
        DvrJob job=plan(2000);recorder().stopForSystem(job.id);DvrJob result=recorder.enqueue(job.id).get(5,TimeUnit.SECONDS);
        assertEquals(DvrJob.State.MISSED,result.state);assertEquals(DvrJob.Reason.SYSTEM_RESTRICTED,result.reason);assertEquals(0,server.getRequestCount());
    }
    @Test public void staleStopCannotCancelAnotherJob()throws Exception{
        DvrJob old=plan(2000);jobs.cancel(old.id,NOW);DvrJob current=plan(2000);server.enqueue(heldBody());
        Future<DvrJob> task=recorder().enqueue(current.id);await(()->new File(root,current.id+".part").length()==376);
        recorder.stop(old.id);recorder.stopForSystem(old.id);elapsed.set(2000);
        assertEquals(DvrJob.State.COMPLETED,task.get(5,TimeUnit.SECONDS).state);assertEquals(1,server.getRequestCount());
    }
    @Test public void recordsUntilMonotonicDeadlineThenPublishesAndCommits()throws Exception{
        DvrJob job=plan(2000);server.enqueue(heldBody());Future<DvrJob> task=recorder().runNext();await(()->new File(root,job.id+".part").length()==376);
        assertFalse(new File(root,job.id+".ts").exists());wallOffset.set(-3600000);elapsed.set(2000);
        DvrJob result=task.get(5,TimeUnit.SECONDS);assertEquals(DvrJob.State.COMPLETED,result.state);assertEquals(376,result.bytesWritten);
        try(DvrFiles.Session session=files.lock()){assertEquals(376,session.completed(result).length());}
        assertEquals("synthetic-test",server.takeRequest().getHeader("Authorization"));assertEquals(1,server.getRequestCount());
    }
    @Test public void earlyEofAndEncryptedPlaylistAreNeverReportedAsCompleted()throws Exception{
        DvrJob first=plan(2000);server.enqueue(new MockResponse().setBody(new Buffer().write(packets(2))));DvrJob incomplete=recorder().runNext().get(5,TimeUnit.SECONDS);
        assertEquals(DvrJob.Reason.INCOMPLETE,incomplete.reason);assertEquals(376,incomplete.bytesWritten);assertFalse(new File(root,first.id+".ts").exists());
        DvrJob second=plan(2000);server.enqueue(new MockResponse().setBody("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:2,\nsegment.ts\n"));
        assertEquals(DvrJob.Reason.UNSUPPORTED,recorder.runNext().get(5,TimeUnit.SECONDS).reason);assertFalse(new File(root,second.id+".ts").exists());
    }
    @Test public void userCancellationInterruptsBlockedReadAndRetainsOnlyPartial()throws Exception{
        DvrJob job=plan(2000);server.enqueue(heldBody());Future<DvrJob> task=recorder().runNext();await(()->new File(root,job.id+".part").length()==376);recorder.stopCurrent();
        DvrJob result=task.get(5,TimeUnit.SECONDS);assertEquals(DvrJob.State.CANCELLED,result.state);assertEquals(DvrJob.Reason.USER,result.reason);assertEquals(376,result.bytesWritten);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void externalCancelCannotBeOverwrittenByDeadlineCompletion()throws Exception{
        DvrJob job=plan(2000);server.enqueue(heldBody());Future<DvrJob> task=recorder().runNext();await(()->new File(root,job.id+".part").length()==376);
        jobs.cancel(job.id,NOW+1);elapsed.set(2000);DvrJob result=task.get(5,TimeUnit.SECONDS);assertEquals(DvrJob.State.CANCELLED,result.state);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void physicalQuotaFailureDoesNotPublishOrReconnect()throws Exception{
        DvrJob job=plan(2000);files=new DvrFiles(root,()->188,()->0);server.enqueue(new MockResponse().setBody(new Buffer().write(packets(2))));
        DvrJob result=recorder().runNext().get(5,TimeUnit.SECONDS);assertEquals(DvrJob.Reason.STORAGE,result.reason);assertFalse(new File(root,job.id+".ts").exists());assertEquals(1,server.getRequestCount());
    }
    @Test public void staleTailAtDeadlineCannotBecomeCompleted()throws Exception{
        DvrJob job=plan(10000);server.enqueue(heldBody());Future<DvrJob> task=recorder().runNext();await(()->new File(root,job.id+".part").length()==376);elapsed.set(10000);
        assertEquals(DvrJob.Reason.INCOMPLETE,task.get(5,TimeUnit.SECONDS).reason);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void startupRecoversInterruptedFileAndRejectsOldClaim()throws Exception{
        DvrJob job=plan(2000);DvrService.Claim old=jobs.claimNext(NOW);
        try(DvrFiles.Session session=files.lock()){session.begin(job.id).append(packets(1),0,188);}
        assertNull(recorder().runNext().get(5,TimeUnit.SECONDS));assertEquals(DvrJob.State.INTERRUPTED,jobs.get(job.id).state);assertEquals(188,jobs.get(job.id).bytesWritten);assertFalse(jobs.complete(old,NOW+2000));assertEquals(0,server.getRequestCount());
    }
    @Test public void busyStorageDoesNotClaimOrCancelScheduledJob()throws Exception{
        DvrJob job=plan(2000);
        try(DvrFiles.Session ignored=files.lock()){assertNull(recorder().runNext().get(5,TimeUnit.SECONDS));assertEquals(DvrJob.State.SCHEDULED,jobs.get(job.id).state);assertEquals(0,server.getRequestCount());}
    }
    @Test public void droppedTransportRemainsPartialAndIsNotSilentlyReconnected()throws Exception{
        DvrJob job=plan(10000);server.enqueue(new MockResponse().setBody(new Buffer().write(packets(50))).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY));
        DvrJob result=recorder().runNext().get(5,TimeUnit.SECONDS);assertEquals(DvrJob.State.FAILED,result.state);assertEquals(DvrJob.Reason.NETWORK,result.reason);
        assertTrue(result.bytesWritten>0);assertEquals(0,result.bytesWritten%188);assertFalse(new File(root,job.id+".ts").exists());assertEquals(1,server.getRequestCount());
    }
    @Test public void redirectsDoNotForwardStreamHeadersOrCreateCompletedFile()throws Exception{
        DvrJob job=plan(2000);try(MockWebServer target=new MockWebServer()){
            target.start();server.enqueue(new MockResponse().setResponseCode(302).addHeader("Location",target.url("/private")));
            assertEquals(DvrJob.Reason.NETWORK,recorder().runNext().get(5,TimeUnit.SECONDS).reason);assertEquals(0,target.getRequestCount());assertFalse(new File(root,job.id+".ts").exists());
        }
    }
    @Test public void deadlineCancelsBlockedHeadersWithoutPublishingEmptyRecording()throws Exception{
        DvrJob job=plan(2000);server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));Future<DvrJob> task=recorder().runNext();assertNotNull(server.takeRequest(5,TimeUnit.SECONDS));elapsed.set(2000);
        assertEquals(DvrJob.Reason.INCOMPLETE,task.get(5,TimeUnit.SECONDS).reason);assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void missingCompletedArtifactIsReconciledBeforeNextClaim()throws Exception{
        DvrJob job=plan(2000);server.enqueue(heldBody());Future<DvrJob> task=recorder().runNext();await(()->new File(root,job.id+".part").length()==376);elapsed.set(2000);
        assertEquals(DvrJob.State.COMPLETED,task.get(5,TimeUnit.SECONDS).state);assertTrue(new File(root,job.id+".ts").delete());
        assertNull(recorder.runNext().get(5,TimeUnit.SECONDS));assertEquals(DvrJob.Reason.STORAGE,jobs.get(job.id).reason);assertEquals(0,jobs.get(job.id).bytesWritten);
    }
    @Test public void deliberateNewRecordingQueuesBehindCancelledWriterCleanup()throws Exception{
        DvrJob first=plan(2000);server.enqueue(heldBody());Future<DvrJob> old=recorder().enqueueNext();await(()->new File(root,first.id+".part").length()==376);
        jobs.cancel(first.id,NOW+1);DvrJob second=plan(2000);server.enqueue(heldBody());Future<DvrJob> next=recorder.enqueueNext();
        assertEquals(DvrJob.State.CANCELLED,old.get(5,TimeUnit.SECONDS).state);await(()->{if(next.isDone())try{DvrJob early=next.get();fail("Next writer ended before data: "+(early==null?"null":early.state+"/"+early.reason+" "+networkFailure()));}catch(Exception error){throw new AssertionError(error);}return new File(root,second.id+".part").length()==376;});elapsed.set(2000);
        DvrJob result=next.get(5,TimeUnit.SECONDS);assertEquals(second.id,result.id);assertEquals(DvrJob.State.COMPLETED,result.state);assertEquals(2,server.getRequestCount());
    }
}
