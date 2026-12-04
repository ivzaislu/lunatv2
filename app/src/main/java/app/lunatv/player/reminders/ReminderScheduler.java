package app.lunatv.player.reminders;
import android.app.*;
import android.content.*;
import android.net.Uri;
import app.lunatv.player.data.*;
import app.lunatv.player.recording.DvrAlarmScheduler;
import app.lunatv.player.model.ProgrammeReminder;
import java.util.concurrent.*;
public final class ReminderScheduler {
    public static final String FIRE="app.lunatv.REMINDER_ALARM";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();private final ReminderDispatch dispatch;private final ReminderService jobs;private final Context app;
    public ReminderScheduler(Context context,ReminderService jobs){this.app=context.getApplicationContext();this.jobs=jobs;AlarmManager alarms=app.getSystemService(AlarmManager.class);SharedPreferences state=app.getSharedPreferences("reminder_alarm",0);
        dispatch=new ReminderDispatch(jobs,new ReminderDispatch.Platform(){
            private PendingIntent intent(String uri,String id,long revision){Intent intent=new Intent(app,ReminderReceiver.class).setAction(FIRE).setData(Uri.parse(uri));if(id!=null)intent.putExtra("id",id).putExtra("revision",revision);return PendingIntent.getBroadcast(app,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
            public boolean ready(){return DvrAlarmScheduler.exact(app)&&ReminderPlatform.visible(app);}
            public void cancelTimer(){String uri=state.getString("armed",null);if(uri!=null){PendingIntent old=intent(uri,null,0);if(alarms!=null)alarms.cancel(old);old.cancel();state.edit().remove("armed").commit();}}
            public void arm(ProgrammeReminder row,long when){if(alarms==null)throw new IllegalStateException();String uri="lunatv-reminder://alarm/"+row.id+"/"+row.revision;state.edit().putString("armed",uri).commit();alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,when,intent(uri,row.id,row.revision));}
            public boolean post(ProgrammeReminder row){return ReminderPlatform.post(app,row);}public void withdraw(String id){ReminderPlatform.withdraw(app,id);}
        });
    }
    public void refresh(){receive(null,0,false,null);}
    public void enabledChanged(boolean enabled,long revision){worker.execute(()->{try{if(!enabled)jobs.disable(revision);dispatch.refresh(System.currentTimeMillis(),false);}catch(RuntimeException unavailable){}});}
    public void receive(String id,long revision,boolean boot,Runnable finished){worker.execute(()->{try{if(id==null)dispatch.refresh(System.currentTimeMillis(),boot);else dispatch.fire(id,revision,System.currentTimeMillis());}catch(RuntimeException unavailable){}finally{if(finished!=null)finished.run();}});}
}
