package app.lunatv.player.recording;
import app.lunatv.player.data.*;
import app.lunatv.player.model.DvrJob;
/** Blocking serial orchestration; no network access, and no direct recording from boot recovery. */
public final class DvrSchedule {
    public interface Platform {boolean ready();void cancel();void arm(DvrJob job,long when);boolean start(String id);}
    private final DvrService jobs;private final Platform platform;
    public DvrSchedule(DvrService jobs,Platform platform){this.jobs=jobs;this.platform=platform;}
    public synchronized void refresh(long now,boolean boot){
        if(boot){jobs.recoverInterrupted(now);jobs.missPlanned(now,true,DvrJob.Reason.PROCESS_RESTART);}
        refresh(now,null);
    }
    private void refresh(long now,String excluded){
        platform.cancel();DvrJob next=jobs.nextPlanned(now,excluded);if(next==null)return;
        if(!platform.ready()){jobs.missPlanned(now,false,DvrJob.Reason.SYSTEM_RESTRICTED);return;}
        try{platform.arm(next,Math.max(now+1000,next.dueMs));}catch(RuntimeException denied){platform.cancel();jobs.missPlanned(now,false,DvrJob.Reason.SYSTEM_RESTRICTED);}
    }
    public synchronized void fire(String id,long revision,long now){
        DvrJob job=jobs.nextPlanned(now,null);String dispatched=null;
        if(job!=null&&job.id.equals(id)&&job.revision==revision&&job.dueMs<=now&&!DvrPolicy.tooLate(job.dueMs,now)){
            try{if(platform.ready()&&platform.start(id))dispatched=id;else jobs.restrict(id,now);}catch(RuntimeException denied){jobs.restrict(id,now);}
        }
        refresh(now,dispatched);
    }
    public synchronized void disable(long now){jobs.cancelScheduled(now);refresh(now,null);}
}
