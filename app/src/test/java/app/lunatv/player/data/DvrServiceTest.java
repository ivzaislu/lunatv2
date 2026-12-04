package app.lunatv.player.data;

import android.content.Context;
import android.database.Cursor;
import app.lunatv.player.model.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class DvrServiceTest {
    private static final String NAME="dvr-service-test.db";
    private static final long NOW=1700000000000L,END=NOW+600000;
    private Context context;private ChannelDb db;private DvrSettings settings;private DvrService dvr;private SourceConfiguration config;private String key;
    private static Channel channel(String url){return new Channel("Demo channel",url,"News","","","provider-1","1","","",0,Collections.singletonMap("Authorization","synthetic-stream-key"),Collections.emptyMap());}
    private static Playlist playlist(Channel channel){return new Playlist(Collections.singletonList(channel),Collections.emptyList(),Collections.emptyMap());}
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());
        context.getSharedPreferences(NAME,0).edit().clear().commit();settings=new DvrSettings(context.getSharedPreferences(NAME,0));settings.setEnabled(true);dvr=db.dvr(settings);
        Map<String,String> headers=new LinkedHashMap<>();headers.put("X-One","1");headers.put("X-Two","2");
        config=new SourceConfiguration(new IptvSource("source",IptvSource.Type.M3U,"Demo","https://example.test/list?key=synthetic-source-key",headers),"demo","synthetic-password","","AUTO","PAGED");
        db.install(config,playlist(channel("https://example.test/live?key=synthetic-stream-key")));key=db.channels(null,false,false).get(0).key;
    }
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private DvrJob plan(long start,long end)throws Exception{return dvr.schedule(config,key,"Programme synthetic-title",start,end,NOW);}
    @Test public void repeatPreparationNeverTakesOwnershipOfExistingPlan()throws Exception{
        DvrService.Prepared first=dvr.prepare(config,key,"Original",NOW+60000,END,NOW);
        DvrService.Prepared repeated=dvr.prepare(config,key,"Another title",NOW+60000,END,NOW+1);
        assertTrue(first.created);assertFalse(repeated.created);assertEquals(first.job.id,repeated.job.id);assertEquals("Original",repeated.job.title);
        // The screen only cancels work which it created when its asynchronous result arrives after onStop.
        if(repeated.created)dvr.cancel(repeated.job.id,NOW+2);
        assertEquals(DvrJob.State.SCHEDULED,dvr.get(first.job.id).state);assertEquals(1,dvr.list(100,0).size());
    }
    private static final class Alarm implements app.lunatv.player.recording.DvrSchedule.Platform {
        boolean ready=true,accepted=true,throwsOnArm;DvrJob armed;long when;List<String> starts=new ArrayList<>();
        public boolean ready(){return ready;}public void cancel(){armed=null;}
        public void arm(DvrJob job,long when){if(throwsOnArm)throw new SecurityException();armed=job;this.when=when;}
        public boolean start(String id){starts.add(id);return accepted;}
    }
    @Test public void scheduleArmsOnlyNearestFutureAndAdvancesAfterCancellation()throws Exception{
        Alarm alarm=new Alarm();app.lunatv.player.recording.DvrSchedule runner=new app.lunatv.player.recording.DvrSchedule(dvr,alarm);
        DvrJob first=plan(NOW+60000,END),next=plan(END,END+600000);runner.refresh(NOW,false);
        assertEquals(first.id,alarm.armed.id);assertEquals(first.dueMs,alarm.when);assertTrue(alarm.starts.isEmpty());
        dvr.cancel(first.id,NOW+1);runner.refresh(NOW+1,false);assertEquals(next.id,alarm.armed.id);
        runner.fire(first.id,first.revision,NOW+60000);assertTrue(alarm.starts.isEmpty());assertEquals(next.id,alarm.armed.id);
    }
    @Test public void alarmRejectsEarlyOrStaleRevisionAndStartsOnlyDuePlan()throws Exception{
        Alarm alarm=new Alarm();app.lunatv.player.recording.DvrSchedule runner=new app.lunatv.player.recording.DvrSchedule(dvr,alarm);DvrJob job=plan(NOW+60000,END);
        runner.fire(job.id,job.revision,NOW);runner.fire(job.id,job.revision+1,job.dueMs);assertTrue(alarm.starts.isEmpty());
        runner.fire(job.id,job.revision,job.dueMs);assertEquals(Collections.singletonList(job.id),alarm.starts);assertNull(alarm.armed);
    }
    @Test public void deniedExactAccessOrArmFailureDoesNotLeaveFalseScheduledPlan()throws Exception{
        Alarm alarm=new Alarm();alarm.ready=false;app.lunatv.player.recording.DvrSchedule runner=new app.lunatv.player.recording.DvrSchedule(dvr,alarm);
        DvrJob first=plan(NOW+60000,END);runner.refresh(NOW,false);assertEquals(DvrJob.Reason.SYSTEM_RESTRICTED,dvr.get(first.id).reason);assertNull(alarm.armed);
        alarm.ready=true;alarm.throwsOnArm=true;DvrJob second=plan(NOW+60000,END);runner.refresh(NOW,false);
        assertEquals(DvrJob.State.MISSED,dvr.get(second.id).state);assertTrue(alarm.starts.isEmpty());
    }
    @Test public void alarmStartRejectionAndLateDeliveryDoNotClaimOrDownload()throws Exception{
        Alarm alarm=new Alarm();alarm.accepted=false;app.lunatv.player.recording.DvrSchedule runner=new app.lunatv.player.recording.DvrSchedule(dvr,alarm);
        DvrJob first=plan(NOW+60000,END);runner.fire(first.id,first.revision,first.dueMs);assertEquals(DvrJob.Reason.SYSTEM_RESTRICTED,dvr.get(first.id).reason);
        alarm.starts.clear();DvrJob second=plan(NOW+60000,END);runner.fire(second.id,second.revision,second.dueMs+DvrPolicy.LATE_GRACE_MS+1);
        assertTrue(alarm.starts.isEmpty());assertNull(alarm.armed);assertEquals(DvrJob.Reason.TOO_LATE,dvr.get(second.id).reason);
    }
    @Test public void bootOnlyRearmsFutureAndMarksDueOrRunningAsInterrupted()throws Exception{
        DvrJob current=plan(NOW, NOW+10000);assertNotNull(dvr.claimNext(NOW,current.id));
        DvrJob due=plan(NOW+20000,NOW+40000),future=plan(NOW+60000,END);Alarm alarm=new Alarm();
        new app.lunatv.player.recording.DvrSchedule(dvr,alarm).refresh(NOW+20000,true);
        assertEquals(DvrJob.State.INTERRUPTED,dvr.get(current.id).state);assertEquals(DvrJob.State.MISSED,dvr.get(due.id).state);
        assertEquals(future.id,alarm.armed.id);assertTrue(alarm.starts.isEmpty());
    }
    @Test public void sourceChangeAndDisableInvalidateAlarmBeforeStart()throws Exception{
        DvrJob first=plan(NOW+60000,END);Alarm alarm=new Alarm();app.lunatv.player.recording.DvrSchedule runner=new app.lunatv.player.recording.DvrSchedule(dvr,alarm);
        db.setSourceEnabled(config.source.id,false);runner.fire(first.id,first.revision,first.dueMs);assertTrue(alarm.starts.isEmpty());assertNull(alarm.armed);
        db.setSourceEnabled(config.source.id,true);DvrJob second=plan(NOW+60000,END);settings.setEnabled(false);settings.setEnabled(true);runner.disable(NOW+1);
        assertEquals(DvrJob.State.CANCELLED,dvr.get(second.id).state);runner.fire(second.id,second.revision,second.dueMs);assertTrue(alarm.starts.isEmpty());
    }
    @Test public void manualPendingJobIsNeverLaunchedByScheduleRefresh()throws Exception{
        DvrJob manual=plan(NOW,END);Alarm alarm=new Alarm();new app.lunatv.player.recording.DvrSchedule(dvr,alarm).refresh(NOW,false);
        assertNull(alarm.armed);assertTrue(alarm.starts.isEmpty());assertEquals(DvrJob.State.SCHEDULED,dvr.get(manual.id).state);
    }
    @Test public void targetedClaimNeverTakesAnotherDueJob()throws Exception{
        DvrJob first=plan(NOW,END),future=plan(END,END+600000);
        assertNull(dvr.claimNext(NOW,future.id));assertEquals(DvrJob.State.SCHEDULED,dvr.get(first.id).state);
        assertEquals(first.id,dvr.claimNext(NOW,first.id).job.id);
    }
    @Test public void restrictionInvalidatesClaimButPreservesTerminalResults()throws Exception{
        DvrJob first=plan(NOW,END);DvrService.Claim claim=dvr.claimNext(NOW,first.id);dvr.restrict(first.id,NOW+1);
        assertEquals(DvrJob.State.INTERRUPTED,dvr.get(first.id).state);assertFalse(dvr.progress(claim,376,NOW+2));assertFalse(dvr.complete(claim,END));
        DvrJob second=plan(NOW,END);DvrService.Claim fresh=dvr.claimNext(NOW,second.id);assertTrue(dvr.progress(fresh,376,NOW+2));assertTrue(dvr.complete(fresh,END));
        dvr.restrict(second.id,END+1);assertEquals(DvrJob.State.COMPLETED,dvr.get(second.id).state);
        DvrJob third=plan(END,END+600000);dvr.cancel(third.id,END);dvr.restrict(third.id,END+1);assertEquals(DvrJob.State.CANCELLED,dvr.get(third.id).state);
    }
    @Test public void disabledStaleOrInvisibleSourceCannotCreatePlan()throws Exception{
        settings.setEnabled(false);assertEquals(DvrException.Kind.DISABLED,assertThrows(DvrException.class,()->plan(NOW,END)).kind);settings.setEnabled(true);
        SourceConfiguration changed=new SourceConfiguration(config.source,"new","different","","AUTO","PAGED");db.updateConfiguration(changed);
        assertEquals(DvrException.Kind.SOURCE_CHANGED,assertThrows(DvrException.class,()->plan(NOW,END)).kind);
        db.updateConfiguration(config);db.setSourceEnabled(config.source.id,false);
        assertEquals(DvrException.Kind.SOURCE_UNAVAILABLE,assertThrows(DvrException.class,()->plan(NOW,END)).kind);assertTrue(dvr.list(100,0).isEmpty());
    }
    @Test public void paddingConflictsAndSchedulesSurviveDatabaseReopen()throws Exception{
        settings.setBeforeMinutes(1);settings.setAfterMinutes(1);DvrJob first=plan(NOW+120000,NOW+240000);
        assertEquals(DvrException.Kind.CONFLICT,assertThrows(DvrException.class,()->plan(NOW+300000,NOW+420000)).kind);
        settings.setBeforeMinutes(0);settings.setAfterMinutes(0);plan(NOW+300000,NOW+420000);
        db.close();db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());dvr=db.dvr(settings);assertEquals(2,dvr.list(1,0).size()+dvr.list(1,1).size());
        assertEquals(first.id,dvr.claimNext(NOW+60000).job.id);assertThrows(IllegalArgumentException.class,()->dvr.list(101,0));
    }
    @Test public void schedulesIdempotentlyAndRejectsOverlapsButAllowsAdjacentJobs()throws Exception{
        DvrJob first=plan(NOW,END);assertEquals(first.id,plan(NOW,END).id);assertEquals(DvrJob.State.SCHEDULED,first.state);
        assertEquals(DvrException.Kind.CONFLICT,assertThrows(DvrException.class,()->plan(NOW+1,END+1)).kind);
        DvrJob next=plan(END,END+600000);assertNotEquals(first.id,next.id);assertEquals(2,dvr.list(100,0).size());
        DvrService.Claim claim=dvr.claimNext(NOW);assertEquals(first.id,claim.job.id);assertNull(dvr.claimNext(NOW+1));
        assertTrue(dvr.progress(claim,376,NOW+10));assertTrue(dvr.complete(claim,END));assertEquals(DvrJob.State.COMPLETED,dvr.get(first.id).state);
        assertEquals(next.id,dvr.claimNext(END).job.id);assertFalse(dvr.progress(claim,752,END+1));
    }
    @Test public void claimsAreAtomicAcrossTwoWorkers()throws Exception{
        plan(NOW,END);ExecutorService workers=Executors.newFixedThreadPool(2);CountDownLatch go=new CountDownLatch(1);
        try{
            Callable<DvrService.Claim> request=()->{assertTrue(go.await(5,TimeUnit.SECONDS));return db.dvr(settings).claimNext(NOW);};
            Future<DvrService.Claim> a=workers.submit(request),b=workers.submit(request);go.countDown();
            DvrService.Claim ca=a.get(5,TimeUnit.SECONDS),cb=b.get(5,TimeUnit.SECONDS);assertTrue((ca==null)!=(cb==null));
        }finally{workers.shutdownNow();}
    }
    @Test public void cancelAndRestartRecoveryRejectOldOwnerCallbacks()throws Exception{
        DvrJob job=plan(NOW,END);DvrService.Claim claim=dvr.claimNext(NOW);assertTrue(dvr.progress(claim,188,NOW+1));
        assertTrue(dvr.cancel(job.id,NOW+2));assertFalse(dvr.complete(claim,END));assertFalse(dvr.progress(claim,376,NOW+3));assertFalse(dvr.cancel(job.id,NOW+4));
        assertEquals(DvrJob.State.CANCELLED,dvr.get(job.id).state);assertEquals(188,dvr.get(job.id).bytesWritten);
        DvrJob second=plan(NOW,END);DvrService.Claim interrupted=dvr.claimNext(NOW);assertEquals(second.id,interrupted.job.id);
        dvr.recoverInterrupted(NOW+20);assertEquals(DvrJob.State.INTERRUPTED,dvr.get(second.id).state);assertEquals(DvrJob.Reason.PROCESS_RESTART,dvr.get(second.id).reason);
        assertFalse(dvr.complete(interrupted,END));assertFalse(dvr.active(interrupted,NOW+21));
    }
    @Test public void missedAndTooLateJobsDoNotUnexpectedlyStart()throws Exception{
        DvrJob expired=plan(NOW,NOW+1000);assertNull(dvr.claimNext(NOW+1000));assertEquals(DvrJob.Reason.WINDOW_EXPIRED,dvr.get(expired.id).reason);
        DvrJob late=plan(NOW+2000,END);assertNull(dvr.claimNext(NOW+2000+DvrPolicy.LATE_GRACE_MS+1));assertEquals(DvrJob.State.MISSED,dvr.get(late.id).state);assertEquals(DvrJob.Reason.TOO_LATE,dvr.get(late.id).reason);
    }
    @Test public void connectionChangeAndDisableDoNotResurrectOldClaims()throws Exception{
        DvrJob job=plan(NOW,END);DvrService.Claim claim=dvr.claimNext(NOW);
        SourceConfiguration changed=new SourceConfiguration(config.source,"demo","changed","","AUTO","PAGED");db.updateConfiguration(changed);db.updateConfiguration(config);
        assertFalse(dvr.active(claim,NOW+1));assertEquals(DvrJob.Reason.SOURCE_CHANGED,dvr.get(job.id).reason);
        DvrJob next=plan(NOW,END);DvrService.Claim active=dvr.claimNext(NOW);db.setSourceEnabled(config.source.id,false);db.setSourceEnabled(config.source.id,true);
        assertFalse(dvr.complete(active,END));assertEquals(DvrJob.State.CANCELLED,dvr.get(next.id).state);
    }
    @Test public void sourceRemovalKeepsHistoryButCancelsPendingPlans()throws Exception{
        DvrJob job=plan(NOW,END);db.deleteSource(config.source.id);assertEquals(DvrJob.State.CANCELLED,dvr.get(job.id).state);assertEquals("Programme synthetic-title",dvr.get(job.id).title);
        db.install(config,playlist(channel("https://example.test/live?key=synthetic-stream-key")));assertNull(dvr.claimNext(NOW));
    }
    @Test public void cosmeticChangesAndHeaderOrderPreserveAuthorization()throws Exception{
        plan(NOW,END);DvrService.Claim claim=dvr.claimNext(NOW);
        db.renameSource(config.source.id,"Renamed");db.setPreferences(config.source.id,key,new ChannelPreferences(true,false,"Custom","Mine",1));
        Map<String,String> headers=new LinkedHashMap<>();headers.put("X-Two","2");headers.put("X-One","1");
        SourceConfiguration reordered=new SourceConfiguration(new IptvSource(config.source.id,config.source.type,"Renamed",config.source.endpoint,headers),config.username,config.password,"","AUTO","PAGED");db.updateConfiguration(reordered);
        assertTrue(dvr.active(claim,NOW+1));db.replace(config.source,playlist(channel("https://example.test/different")));assertFalse(dvr.active(claim,NOW+2));
    }
    @Test public void disablingDvrEvenBrieflyInvalidatesActiveClaimAndLeavesFuturePlans()throws Exception{
        DvrJob job=plan(NOW,END),future=plan(END,END+600000);DvrService.Claim claim=dvr.claimNext(NOW);
        settings.setEnabled(false);assertNull(dvr.claimNext(NOW));settings.setEnabled(true);
        assertFalse(dvr.active(claim,NOW+1));assertEquals(DvrJob.Reason.DISABLED,dvr.get(job.id).reason);assertEquals(DvrJob.State.SCHEDULED,dvr.get(future.id).state);
    }
    @Test public void earlyEndAndEmptyOutputCannotBecomeCompleted()throws Exception{
        DvrJob early=plan(NOW,END);DvrService.Claim claim=dvr.claimNext(NOW);dvr.progress(claim,376,NOW+1);
        assertFalse(dvr.complete(claim,NOW+2));assertEquals(DvrJob.Reason.INCOMPLETE,dvr.get(early.id).reason);
        DvrJob empty=plan(NOW,END);assertFalse(dvr.complete(dvr.claimNext(NOW),END));assertEquals(DvrJob.State.FAILED,dvr.get(empty.id).state);
    }
    @Test public void progressIsMonotonicAndCountedAcrossFinishedJobs()throws Exception{
        settings.setGigabytes(4);plan(NOW,END);DvrService.Claim first=dvr.claimNext(NOW);assertTrue(dvr.progress(first,settings.bytesLimit()-10,NOW+1));
        assertThrows(IllegalArgumentException.class,()->dvr.progress(first,1,NOW+2));assertTrue(dvr.complete(first,END));
        DvrJob next=plan(END,END+600000);DvrService.Claim second=dvr.claimNext(END);
        assertFalse(dvr.progress(second,11,END+1));assertEquals(DvrJob.Reason.STORAGE,dvr.get(next.id).reason);
    }
    @Test public void protectedMetadataCannotBeSwappedBetweenJobs()throws Exception{
        DvrJob a=plan(NOW,END),b=plan(END,END+600000);byte[] encrypted;
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT payload FROM dvr_jobs WHERE id=?",new String[]{a.id})){assertTrue(c.moveToFirst());encrypted=c.getBlob(0);assertFalse(new String(encrypted,java.nio.charset.StandardCharsets.UTF_8).contains("synthetic-title"));}
        db.getWritableDatabase().execSQL("UPDATE dvr_jobs SET payload=? WHERE id=?",new Object[]{encrypted,b.id});assertThrows(SecretStorageException.class,()->dvr.get(b.id));
        assertFalse(a.toString().contains("synthetic"));assertFalse(dvr.get(a.id).toString().contains("example.test"));
    }
    @Test public void missingKeyCannotBeRecreatedOverRetainedRecordingHistory()throws Exception{
        plan(NOW,END);db.deleteSource(config.source.id);db.close();
        db=new ChannelDb(context,NAME,new SecretCipher(create->{assertFalse("Do not recreate key over DVR history",create);throw new java.security.GeneralSecurityException();}));
        assertThrows(SecretStorageException.class,()->db.install(config,playlist(channel("https://example.test/live"))));
    }
    @Test public void migrationFromNinePreservesExistingChannelsAndArchiveProgress()throws Exception{
        ArchiveProgress.save(db.getWritableDatabase(),config.source.id,key,NOW-2000,NOW-1000,500,NOW);
        db.getWritableDatabase().execSQL("DROP TABLE dvr_jobs");db.getWritableDatabase().setVersion(9);db.close();
        db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());dvr=db.dvr(settings);
        assertEquals(12,db.getReadableDatabase().getVersion());assertEquals(1,db.channels(null,false,false).size());
        assertEquals(500,new CatchupService(db).position(config.source.id,key,NOW-2000,NOW-1000));assertTrue(dvr.list(100,0).isEmpty());assertNotNull(plan(NOW,END));
    }
}
