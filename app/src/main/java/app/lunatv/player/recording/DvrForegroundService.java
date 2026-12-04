package app.lunatv.player.recording;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import androidx.media3.common.util.UnstableApi;
import app.lunatv.player.R;
import app.lunatv.player.data.AppServices;
import app.lunatv.player.model.DvrJob;
import app.lunatv.player.ui.DvrActivity;
import java.util.concurrent.*;
/** Owns user-started network downloads while the TV activity is gone. Not an alarm scheduler. */
@UnstableApi
public final class DvrForegroundService extends Service {
    public static final String RECORD="app.lunatv.DVR_RECORD",STOP="app.lunatv.DVR_STOP";
    private static final int NOTICE=410;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService waiter=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService reports=Executors.newSingleThreadScheduledExecutor();
    private AppServices services;private volatile Owner owner;private volatile boolean destroyed;private boolean finished;private int lastStart;private PowerManager.WakeLock wake;
    private static final class Owner {final String id;final Future<DvrJob> work;Owner(String id,Future<DvrJob> work){this.id=id;this.work=work;}}
    public void onCreate(){super.onCreate();services=AppServices.get(this);DvrPlatform.channel(this);PowerManager power=getSystemService(PowerManager.class);if(power!=null){wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"LunaTV:DVR");wake.setReferenceCounted(false);}reports.scheduleWithFixedDelay(this::report,1,1,TimeUnit.SECONDS);}
    private Notification notification(String id,DvrJob job){
        PendingIntent open=PendingIntent.getActivity(this,0,DvrActivity.intent(this,null),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,DvrPlatform.CHANNEL):new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(job==null?getString(R.string.dvr_bg_preparing):job.title).setContentText(job==null?getString(R.string.dvr_bg_preparing):getString(R.string.dvr_bg_progress,job.bytesWritten/1048576)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE);
        if(id!=null)builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_delete,getString(R.string.dvr_cancel),DvrPlatform.stopAction(this,id)).build());return builder.build();
    }
    public int onStartCommand(Intent intent,int flags,int startId){
        lastStart=startId;String id=intent==null?null:intent.getStringExtra("job");
        if(id==null||!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")){if(owner==null)stopSelf(startId);return START_NOT_STICKY;}
        if(STOP.equals(intent.getAction())){
            Owner target=owner;services.dvrRecorder.stop(id);reports.execute(()->{try{services.dvr.cancel(id,System.currentTimeMillis());}finally{main.post(()->{if(owner==target&&target!=null&&id.equals(target.id)){target.work.cancel(true);finish(target);}else if(owner==null)stopSelf();});}});return START_NOT_STICKY;
        }
        if(!RECORD.equals(intent.getAction()))return START_NOT_STICKY;
        // A redelivered start must not replace the owner or enqueue the same job twice.
        if(owner!=null&&!owner.work.isDone()){
            if(!owner.id.equals(id))reports.execute(()->services.dvr.restrict(id,System.currentTimeMillis()));
            return START_NOT_STICKY;
        }
        try{
            if(!DvrPlatform.notifications(this))throw new SecurityException();
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTICE,notification(id,null),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(NOTICE,notification(id,null));
            if(wake!=null){if(wake.isHeld())wake.release();wake.acquire(60000);}
            Owner next=new Owner(id,services.dvrRecorder.enqueue(id));owner=next;
            waiter.execute(()->{boolean failed=false;try{failed=next.work.get()==null;}catch(Exception error){failed=true;}if(failed)try{services.dvr.restrict(id,System.currentTimeMillis());}catch(RuntimeException ignored){}main.post(()->finish(next));});
        }catch(RuntimeException restricted){reports.execute(()->services.dvr.restrict(id,System.currentTimeMillis()));stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
        return START_NOT_STICKY;
    }
    private void report(){Owner current=owner;if(destroyed||current==null)return;try{DvrJob job=services.dvr.get(current.id);main.post(()->{
        if(destroyed||owner!=current)return;
        if(!DvrPlatform.notifications(this)){services.dvrRecorder.stopForSystem(current.id);reports.execute(()->services.dvr.restrict(current.id,System.currentTimeMillis()));current.work.cancel(true);finish(current);return;}
        if(job!=null&&job.state==DvrJob.State.RECORDING){getSystemService(NotificationManager.class).notify(NOTICE,notification(current.id,job));if(wake!=null&&(!wake.isHeld()||wakeRemainingFor!=current)){if(wake.isHeld())wake.release();wake.acquire(Math.max(1000,Math.min(24*60*60*1000L+30000,job.captureEndMs-System.currentTimeMillis()+30000)));wakeRemainingFor=current;}}
    });}catch(RuntimeException ignored){} }
    private Owner wakeRemainingFor;
    private void finish(Owner expected){if(destroyed||owner!=expected)return;boolean stopping=stopSelfResult(lastStart);if(stopping){finished=true;stopForeground(STOP_FOREGROUND_REMOVE);if(wake!=null&&wake.isHeld())wake.release();}}
    /** Android 15 dataSync timeout: release foreground status immediately, then finish metadata off main. */
    public void onTimeout(int startId,int type){restrictCurrent();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    private void restrictCurrent(){Owner current=owner;if(current==null)return;services.dvrRecorder.stopForSystem(current.id);current.work.cancel(true);reports.execute(()->services.dvr.restrict(current.id,System.currentTimeMillis()));}
    public void onDestroy(){destroyed=true;if(!finished)restrictCurrent();reports.shutdown();waiter.shutdownNow();if(wake!=null&&wake.isHeld())wake.release();super.onDestroy();}
    public IBinder onBind(Intent intent){return null;}
}
