package app.lunatv.player.recording;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import app.lunatv.player.data.DvrService;
import app.lunatv.player.model.DvrJob;
import java.util.concurrent.*;
/** One durable RTC_WAKEUP alarm, replaced serially; SQLite remains authoritative. */
public final class DvrAlarmScheduler {
    public static final String FIRE="app.lunatv.DVR_ALARM";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final DvrSchedule schedule;
    public DvrAlarmScheduler(Context context,DvrService jobs){
        Context app=context.getApplicationContext();AlarmManager alarms=app.getSystemService(AlarmManager.class);SharedPreferences state=app.getSharedPreferences("dvr_alarm",0);
        schedule=new DvrSchedule(jobs,new DvrSchedule.Platform(){
            public boolean ready(){return exact(app)&&DvrPlatform.notifications(app);}
            private PendingIntent intent(String uri,String id,long revision){Intent intent=new Intent(app,DvrAlarmReceiver.class).setAction(FIRE).setData(Uri.parse(uri));if(id!=null)intent.putExtra("job",id).putExtra("revision",revision);return PendingIntent.getBroadcast(app,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
            public void cancel(){String uri=state.getString("armed",null);if(uri!=null){PendingIntent old=intent(uri,null,0);if(alarms!=null)alarms.cancel(old);old.cancel();state.edit().remove("armed").commit();}}
            public void arm(DvrJob job,long when){if(alarms==null)throw new IllegalStateException();String uri="lunatv-dvr://alarm/"+job.id+"/"+job.revision;state.edit().putString("armed",uri).commit();alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,when,intent(uri,job.id,job.revision));}
            public boolean start(String id){return DvrPlatform.start(app,id);}
        });
    }
    public static boolean exact(Context context){AlarmManager alarms=context.getSystemService(AlarmManager.class);return alarms!=null&&(Build.VERSION.SDK_INT<31||alarms.canScheduleExactAlarms());}
    public static void request(Activity activity){if(Build.VERSION.SDK_INT>=31)try{activity.startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+activity.getPackageName())));}catch(ActivityNotFoundException ignored){}}
    public void refresh(){submit(()->schedule.refresh(System.currentTimeMillis(),false),null);}
    public void enabledChanged(boolean enabled){long now=System.currentTimeMillis();if(enabled)refresh();else submit(()->schedule.disable(now),null);}
    public void receive(String id,long revision,boolean boot,Runnable finished){submit(()->{if(id==null)schedule.refresh(System.currentTimeMillis(),boot);else schedule.fire(id,revision,System.currentTimeMillis());},finished);}
    private void submit(Runnable work,Runnable finished){worker.execute(()->{try{work.run();}catch(RuntimeException ignored){/* Metadata/storage failures do not start an unvalidated download. */}finally{if(finished!=null)finished.run();}});}
}
