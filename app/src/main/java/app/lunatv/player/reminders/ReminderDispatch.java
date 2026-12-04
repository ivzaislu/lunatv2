package app.lunatv.player.reminders;
import app.lunatv.player.data.ReminderService;
import app.lunatv.player.model.ProgrammeReminder;
/** Serial, network-free dispatch. A successful notify is not proof the user saw the reminder. */
public final class ReminderDispatch {
    public interface Platform {boolean ready();void cancelTimer();void arm(ProgrammeReminder row,long when);boolean post(ProgrammeReminder row);void withdraw(String id);}
    private final ReminderService jobs;private final Platform platform;private boolean recovered;
    public ReminderDispatch(ReminderService jobs,Platform platform){this.jobs=jobs;this.platform=platform;}
    public synchronized void refresh(long now,boolean boot){if(!recovered||boot){jobs.recover(now,boot);recovered=true;}platform.cancelTimer();ProgrammeReminder next=jobs.next(now);if(next==null)return;if(!platform.ready()){jobs.restrict();return;}try{platform.arm(next,Math.max(now+1000,next.due));}catch(RuntimeException denied){platform.cancelTimer();jobs.restrict();}}
    public synchronized void fire(String id,long revision,long now){
        if(!recovered){jobs.recover(now,false);recovered=true;}ProgrammeReminder first=jobs.next(now);
        if(first==null||!first.id.equals(id)||first.revision!=revision||now<first.due){refresh(now,false);return;}
        if(platform.ready())for(int i=0;i<16;i++){
            ProgrammeReminder next=jobs.next(now);if(next==null||next.due>now)break;ProgrammeReminder claim=jobs.claim(next.id,next.revision,now);if(claim==null)break;
            boolean posted=false;try{posted=platform.ready()&&platform.post(claim);}catch(RuntimeException denied){}if(!jobs.finish(claim,posted))platform.withdraw(claim.id);
        }
        refresh(now,false);
    }
}
