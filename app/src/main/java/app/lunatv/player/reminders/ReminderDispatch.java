package app.lunatv.player.reminders;
import app.lunatv.player.data.ReminderService;
import app.lunatv.player.model.ProgrammeReminder;
import java.util.function.LongSupplier;
/** Serial, network-free dispatch. A successful notify is not proof the user saw the reminder. */
public final class ReminderDispatch {
    public interface Platform {boolean ready();void cancelTimer();void arm(ProgrammeReminder row,long when);boolean post(ProgrammeReminder row);void withdraw(String id);}
    private final ReminderService jobs;private final Platform platform;private boolean recovered,uncertain;
    public ReminderDispatch(ReminderService jobs,Platform platform){this.jobs=jobs;this.platform=platform;}
    private boolean ready(){try{return platform.ready();}catch(RuntimeException denied){return false;}}
    private void recover(long now,boolean boot){if(!recovered||boot||uncertain){jobs.recover(now,boot,uncertain?ProgrammeReminder.Reason.DELIVERY_UNCONFIRMED:ProgrammeReminder.Reason.PROCESS_RESTART);uncertain=false;recovered=true;}}
    public synchronized void refresh(long now,boolean boot){recover(now,boot);platform.cancelTimer();ProgrammeReminder next=jobs.next(now);if(next==null)return;if(!ready()){jobs.restrict();return;}try{platform.arm(next,Math.max(now+1000,next.due));}catch(RuntimeException denied){platform.cancelTimer();jobs.restrict();}}
    private void withdraw(String id){try{platform.withdraw(id);}catch(RuntimeException unavailable){/* OS cleanup cannot be guaranteed; never promote the database result to SENT. */}}
    private void finish(ProgrammeReminder claim,boolean posted,long now){
        boolean committed=false;
        try{try{committed=jobs.finish(claim,posted,now);}catch(RuntimeException storage){uncertain=true;try{jobs.finish(claim,false,now);}catch(RuntimeException stillUnavailable){storage.addSuppressed(stillUnavailable);throw storage;}}}
        finally{if(!committed)withdraw(claim.id);}
    }
    public void fire(String id,long revision,long now){fire(id,revision,()->now);}
    public synchronized void fire(String id,long revision,LongSupplier clock){
        long now=clock.getAsLong();recover(now,false);ProgrammeReminder first=jobs.next(now);
        if(first==null||!first.id.equals(id)||first.revision!=revision||now<first.due){refresh(clock.getAsLong(),false);return;}
        if(ready())for(int i=0;i<16;i++){
            now=clock.getAsLong();ProgrammeReminder next=jobs.next(now);if(next==null||next.due>now)break;ProgrammeReminder claim=jobs.claim(next.id,next.revision,now);if(claim==null)break;
            boolean posted=false;try{posted=ready()&&platform.post(claim);posted=posted&&ready();}catch(RuntimeException denied){}finish(claim,posted,clock.getAsLong());
        }
        refresh(clock.getAsLong(),false);
    }
}
