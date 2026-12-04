package app.lunatv.player.recording;
import android.content.*;
import android.app.AlarmManager;
import app.lunatv.player.data.AppServices;
/** Boot/package/time/access events only rearm; recording starts exclusively from a validated exact alarm. */
public final class DvrAlarmReceiver extends BroadcastReceiver {
    public void onReceive(Context context,Intent intent){
        String action=intent==null?null:intent.getAction();boolean fire=DvrAlarmScheduler.FIRE.equals(action),boot=Intent.ACTION_BOOT_COMPLETED.equals(action);
        if(!fire&&!boot&&!Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)&&!Intent.ACTION_TIME_CHANGED.equals(action)&&!Intent.ACTION_TIMEZONE_CHANGED.equals(action)&&!AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action))return;
        String id=fire?intent.getStringExtra("job"):null;if(fire&&(id==null||!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")))return;
        PendingResult result=goAsync();try{AppServices.get(context).dvrScheduler.receive(id,intent.getLongExtra("revision",-1),boot,result::finish);}catch(RuntimeException unavailable){result.finish();}
    }
}
