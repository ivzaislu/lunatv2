package app.lunatv.player.reminders;
import android.content.*;
import android.app.AlarmManager;
import app.lunatv.player.data.AppServices;
public final class ReminderReceiver extends BroadcastReceiver {
    public void onReceive(Context context,Intent intent){String action=intent==null?null:intent.getAction();boolean fire=ReminderScheduler.FIRE.equals(action),boot=Intent.ACTION_BOOT_COMPLETED.equals(action);
        if(!fire&&!boot&&!Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)&&!Intent.ACTION_TIME_CHANGED.equals(action)&&!Intent.ACTION_TIMEZONE_CHANGED.equals(action)&&!AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action))return;
        String id=fire?intent.getStringExtra("id"):null;if(fire&&(id==null||!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")))return;
        PendingResult result=goAsync();try{AppServices.get(context).reminderScheduler.receive(id,intent.getLongExtra("revision",-1),boot,result::finish);}catch(RuntimeException unavailable){result.finish();}
    }
}
