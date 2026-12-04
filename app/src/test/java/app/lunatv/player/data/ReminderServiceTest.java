package app.lunatv.player.data;
import android.content.Context;
import android.database.Cursor;
import app.lunatv.player.model.*;
import app.lunatv.player.reminders.ReminderDispatch;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ReminderServiceTest {
    private static final String NAME="reminders-test";private static final long NOW=1700000000000L,START=NOW+600000,END=START+600000;
    private Context context;private ChannelDb db;private ReminderSettings settings;private ReminderService jobs;private SourceConfiguration config;private String a,b;
    @Before public void setup(){context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());context.getSharedPreferences(NAME,0).edit().clear().commit();settings=new ReminderSettings(context.getSharedPreferences(NAME,0));settings.setEnabled(true);jobs=db.reminders(settings);config=SourceConfiguration.defaults(new IptvSource("source",IptvSource.Type.M3U,"Demo","https://example.test/list",Collections.emptyMap()));
        db.install(config,new Playlist(Arrays.asList(new Channel("A","https://example.test/a.ts","","",""),new Channel("B","https://example.test/b.ts","","","")),Collections.emptyList(),Collections.emptyMap()));List<StoredChannel> rows=db.channels(null,false,false);a=rows.get(0).key;b=rows.get(1).key;}
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private EpgProgramme programme(){return new EpgProgramme("",START,END,"Secret title","","","");}
    private ProgrammeReminder add(String key){return jobs.add("source",key,programme(),NOW);}
    private static final class Platform implements ReminderDispatch.Platform {
        boolean ready=true,posted=true,failArm,failReady,failWithdraw;ProgrammeReminder armed;List<String> posts=new ArrayList<>(),withdrawn=new ArrayList<>();java.util.function.Consumer<ProgrammeReminder> afterPost=row->{};
        public boolean ready(){if(failReady)throw new SecurityException();return ready;}public void cancelTimer(){armed=null;}public void arm(ProgrammeReminder row,long when){if(failArm)throw new SecurityException();armed=row;}public boolean post(ProgrammeReminder row){posts.add(row.id);afterPost.accept(row);return posted;}public void withdraw(String id){withdrawn.add(id);if(failWithdraw)throw new SecurityException();}
    }
    @Test public void slowPostRechecksTimeBeforeCommitAndBeforeNextNotification(){
        ProgrammeReminder one=add(a),two=add(b);Platform p=new Platform();java.util.concurrent.atomic.AtomicLong clock=new java.util.concurrent.atomic.AtomicLong(one.due);p.afterPost=row->clock.set(row.due+ReminderService.GRACE+1);
        ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);ProgrammeReminder first=jobs.next(one.due);dispatch.fire(first.id,first.revision,clock::get);
        assertEquals(1,p.posts.size());assertEquals(1,p.withdrawn.size());assertEquals(ProgrammeReminder.Reason.TOO_LATE,jobs.get(one.id).reason);assertEquals(ProgrammeReminder.Reason.TOO_LATE,jobs.get(two.id).reason);
    }
    @Test public void clockRollbackAndPermissionRevocationWithdrawLateResult(){
        ProgrammeReminder row=add(a);Platform p=new Platform();java.util.concurrent.atomic.AtomicLong clock=new java.util.concurrent.atomic.AtomicLong(row.due);p.afterPost=claim->clock.set(claim.due-1000);
        ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);dispatch.fire(row.id,row.revision,clock::get);assertEquals(ProgrammeReminder.Reason.CLOCK_CHANGED,jobs.get(row.id).reason);assertEquals(Collections.singletonList(row.id),p.withdrawn);
        ProgrammeReminder second=add(b);p.afterPost=claim->p.ready=false;dispatch.fire(second.id,second.revision,second.due);assertEquals(ProgrammeReminder.Reason.SYSTEM_RESTRICTED,jobs.get(second.id).reason);assertTrue(p.withdrawn.contains(second.id));
    }
    @Test public void failedSentCommitIsWithdrawnAndDoesNotRemainPosting(){
        ProgrammeReminder row=add(a);db.getWritableDatabase().execSQL("CREATE TRIGGER reject_sent BEFORE UPDATE OF state ON programme_reminders WHEN NEW.state='SENT' BEGIN SELECT RAISE(FAIL,'synthetic commit failure'); END");
        Platform p=new Platform();ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);dispatch.fire(row.id,row.revision,row.due);
        assertEquals(ProgrammeReminder.State.MISSED,jobs.get(row.id).state);assertEquals(ProgrammeReminder.Reason.SYSTEM_RESTRICTED,jobs.get(row.id).reason);assertEquals(Collections.singletonList(row.id),p.withdrawn);
    }
    @Test public void permissionAndWithdrawalExceptionsDoNotLeaveFalsePendingOrSentState(){
        ProgrammeReminder first=add(a);Platform p=new Platform();p.failReady=true;ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);assertEquals(ProgrammeReminder.Reason.SYSTEM_RESTRICTED,jobs.get(first.id).reason);
        p.failReady=false;p.failWithdraw=true;p.posted=false;ProgrammeReminder second=add(b);dispatch.fire(second.id,second.revision,second.due);assertEquals(ProgrammeReminder.State.MISSED,jobs.get(second.id).state);assertEquals(Collections.singletonList(second.id),p.withdrawn);assertNull(p.armed);
    }
    @Test public void persistentCommitFailureRecoversInSameProcessWithoutResending(){
        ProgrammeReminder row=add(a);db.getWritableDatabase().execSQL("CREATE TRIGGER reject_finish BEFORE UPDATE OF state ON programme_reminders WHEN OLD.state='POSTING' BEGIN SELECT RAISE(FAIL,'synthetic storage unavailable'); END");
        Platform p=new Platform();ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);assertThrows(RuntimeException.class,()->dispatch.fire(row.id,row.revision,row.due));assertEquals(ProgrammeReminder.State.POSTING,jobs.get(row.id).state);assertEquals(1,p.posts.size());assertEquals(Collections.singletonList(row.id),p.withdrawn);
        db.getWritableDatabase().execSQL("DROP TRIGGER reject_finish");dispatch.refresh(row.due,false);assertEquals(ProgrammeReminder.Reason.DELIVERY_UNCONFIRMED,jobs.get(row.id).reason);assertEquals(1,p.posts.size());assertNull(p.armed);
    }
    @Test public void notificationTargetCanBeLocatedBeyondFirstPageAndAfterDeletion(){
        ProgrammeReminder first=null;for(int i=0;i<105;i++){ProgrammeReminder row=jobs.add("source",a,new EpgProgramme("",START+i*1000,END+i*1000,"Page "+i,"","",""),NOW);if(i==0)first=row;}
        assertNotNull(first);assertEquals(104,jobs.offsetOf(first.id));assertEquals(first.id,jobs.list(100).get(4).id);
        jobs.cancel(first.id);jobs.delete(first.id);assertEquals(-1,jobs.offsetOf(first.id));
    }
    @Test public void disablingFullHistoryDoesNotSkipRowsWhileCursorWindowChanges(){
        char[] chars=new char[512];Arrays.fill(chars,'\u6f22');String title=new String(chars);db.renameChannel("source",a,title.substring(0,200));
        for(int i=0;i<1000;i++)jobs.add("source",a,new EpgProgramme("",START+i*1000,END+i*1000,title,"","",""),NOW);
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT SUM(length(payload)) FROM programme_reminders",null)){assertTrue(c.moveToFirst());assertTrue(c.getLong(0)>2*1024*1024);}
        settings.setEnabled(false);jobs.disable(settings.revision());int cancelled=0;for(int page=0;page<=900;page+=100)for(ProgrammeReminder row:jobs.list(page)){assertEquals(ProgrammeReminder.State.CANCELLED,row.state);cancelled++;}assertEquals(1000,cancelled);
    }
    @Test public void validatesFutureWindowAndKeepsOriginalLeadTimeForDuplicates(){
        ProgrammeReminder first=add(a);assertEquals(START-300000,first.due);settings.setMinutes(10);ProgrammeReminder same=jobs.add("source",a,programme(),NOW+1);assertEquals(first.id,same.id);assertEquals(first.due,same.due);
        assertThrows(IllegalArgumentException.class,()->jobs.add("source",b,new EpgProgramme("",NOW,END,"Past","","",""),NOW));settings.setEnabled(false);assertThrows(IllegalStateException.class,()->add(b));
    }
    @Test public void claimAndCancelRejectDuplicateOrLateCompletions(){
        ProgrammeReminder row=add(a);assertNull(jobs.claim(row.id,row.revision,row.due-1));ProgrammeReminder claim=jobs.claim(row.id,row.revision,row.due);assertNotNull(claim);assertNull(jobs.claim(row.id,row.revision,row.due));jobs.cancel(row.id);assertFalse(jobs.finish(claim,true,claim.due));assertEquals(ProgrammeReminder.State.CANCELLED,jobs.get(row.id).state);
    }
    @Test public void dispatchesSimultaneousPlansOnceWithoutPlayback(){
        ProgrammeReminder aRow=add(a),bRow=add(b);Platform p=new Platform();ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);assertNotNull(p.armed);assertTrue(p.posts.isEmpty());ProgrammeReminder first=jobs.next(aRow.due);dispatch.fire(first.id,first.revision,first.due);assertEquals(2,p.posts.size());assertEquals(ProgrammeReminder.State.SENT,jobs.get(aRow.id).state);assertEquals(ProgrammeReminder.State.SENT,jobs.get(bRow.id).state);dispatch.fire(first.id,first.revision,first.due);assertEquals(2,p.posts.size());
    }
    @Test public void staleAlarmAndChangedRevisionCannotSendAnotherPlan(){
        ProgrammeReminder row=add(a);Platform p=new Platform();ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);dispatch.fire(row.id,row.revision+1,row.due);assertTrue(p.posts.isEmpty());jobs.cancel(row.id);ProgrammeReminder next=add(b);dispatch.fire(row.id,row.revision,row.due);assertTrue(p.posts.isEmpty());assertEquals(next.id,p.armed.id);
    }
    @Test public void permissionAndArmFailureNeverClaimSuccessfulDelivery(){
        ProgrammeReminder row=add(a);Platform p=new Platform();p.ready=false;new ReminderDispatch(jobs,p).refresh(NOW,false);assertEquals(ProgrammeReminder.Reason.SYSTEM_RESTRICTED,jobs.get(row.id).reason);assertTrue(p.posts.isEmpty());
        ProgrammeReminder another=add(b);p.ready=true;p.failArm=true;new ReminderDispatch(jobs,p).refresh(NOW,false);assertEquals(ProgrammeReminder.State.MISSED,jobs.get(another.id).state);
    }
    @Test public void cancellationDuringPostWithdrawsNotificationAndCannotBeOverwritten(){
        ProgrammeReminder row=add(a);Platform p=new Platform();p.afterPost=claim->jobs.cancel(claim.id);ReminderDispatch dispatch=new ReminderDispatch(jobs,p);dispatch.refresh(NOW,false);dispatch.fire(row.id,row.revision,row.due);assertEquals(ProgrammeReminder.State.CANCELLED,jobs.get(row.id).state);assertEquals(Collections.singletonList(row.id),p.withdrawn);
    }
    @Test public void sourceChangesInvalidatePendingButCosmeticEditsDoNot(){
        ProgrammeReminder row=add(a);db.renameChannel("source",a,"Renamed");assertEquals(row.id,jobs.next(NOW).id);db.updateConfiguration(SourceConfiguration.defaults(new IptvSource("source",IptvSource.Type.M3U,"Other","https://example.test/other",Collections.emptyMap())));assertNull(jobs.next(NOW));assertEquals(ProgrammeReminder.Reason.SOURCE_CHANGED,jobs.get(row.id).reason);
        ProgrammeReminder next=add(b);db.hideChannel("source",b,true);assertNull(jobs.next(NOW));assertEquals(ProgrammeReminder.Reason.SOURCE_UNAVAILABLE,jobs.get(next.id).reason);
    }
    @Test public void bootRecoversPostingAndOnlyRearmsFuturePlans(){
        ProgrammeReminder current=add(a),future=add(b);assertNotNull(jobs.claim(current.id,current.revision,current.due));ProgrammeReminder later=jobs.add("source",a,new EpgProgramme("",END,END+600000,"Later","","",""),NOW);Platform p=new Platform();new ReminderDispatch(jobs,p).refresh(future.due,true);assertTrue(p.posts.isEmpty());assertEquals(later.id,p.armed.id);assertEquals(ProgrammeReminder.Reason.PROCESS_RESTART,jobs.get(current.id).reason);assertEquals(ProgrammeReminder.State.MISSED,jobs.get(future.id).state);
    }
    @Test public void latePlansAreMissedAndBriefDisableDoesNotCancelNewRevision(){
        ProgrammeReminder old=add(a);assertNull(jobs.next(old.due+ReminderService.GRACE+1));assertEquals(ProgrammeReminder.Reason.TOO_LATE,jobs.get(old.id).reason);
        ProgrammeReminder pending=add(a);settings.setEnabled(false);long disabled=settings.revision();settings.setEnabled(true);ProgrammeReminder fresh=add(b);jobs.disable(disabled);assertEquals(ProgrammeReminder.State.CANCELLED,jobs.get(pending.id).state);assertEquals(ProgrammeReminder.State.PENDING,jobs.get(fresh.id).state);
    }
    @Test public void encryptedPayloadCannotBeSwappedAndMigrationPreservesCatalogue(){
        ProgrammeReminder first=add(a),second=add(b);byte[] payload;try(Cursor c=db.getReadableDatabase().rawQuery("SELECT payload FROM programme_reminders WHERE id=?",new String[]{first.id})){assertTrue(c.moveToFirst());payload=c.getBlob(0);assertFalse(new String(payload,java.nio.charset.StandardCharsets.ISO_8859_1).contains("Secret title"));}
        db.getWritableDatabase().execSQL("UPDATE programme_reminders SET payload=? WHERE id=?",new Object[]{payload,second.id});assertThrows(SecretStorageException.class,()->jobs.get(second.id));
        db.getWritableDatabase().execSQL("DROP TABLE programme_reminders");db.getWritableDatabase().setVersion(11);db.close();db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());jobs=db.reminders(settings);assertEquals(12,db.getReadableDatabase().getVersion());assertEquals(2,db.channels(null,false,false).size());assertTrue(jobs.list(0).isEmpty());assertTrue(db.dvr(new DvrSettings(context.getSharedPreferences("dvr-migration",0))).list(100,0).isEmpty());
    }
}
