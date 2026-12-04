package app.lunatv.player.recording;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import app.lunatv.player.R;
/** Platform capabilities. Notification visibility is a product prerequisite, not an OS FGS exemption. */
public final class DvrPlatform {
    public static final String CHANNEL="dvr_recording";
    private DvrPlatform(){}
    public static void channel(Context context){if(Build.VERSION.SDK_INT>=26){NotificationManager manager=context.getSystemService(NotificationManager.class);if(manager!=null)manager.createNotificationChannel(new NotificationChannel(CHANNEL,context.getString(R.string.dvr_notification_channel),NotificationManager.IMPORTANCE_LOW));}}
    public static boolean notifications(Context context){
        channel(context);if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return false;
        NotificationManager manager=context.getSystemService(NotificationManager.class);if(manager==null||!manager.areNotificationsEnabled())return false;
        return Build.VERSION.SDK_INT<26||manager.getNotificationChannel(CHANNEL)==null||manager.getNotificationChannel(CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    public static boolean start(Context context,String job){
        if(!notifications(context))return false;
        try{Intent intent=new Intent(context,DvrForegroundService.class).setAction(DvrForegroundService.RECORD).putExtra("job",job);if(Build.VERSION.SDK_INT>=26)context.startForegroundService(intent);else context.startService(intent);return true;}catch(RuntimeException restricted){return false;}
    }
    public static PendingIntent stopAction(Context context,String id){Intent stop=new Intent(context,DvrForegroundService.class).setAction(DvrForegroundService.STOP).setData(android.net.Uri.parse("lunatv-dvr://stop/"+id)).putExtra("job",id);return PendingIntent.getService(context,0,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    public static void notificationSettings(Activity activity){
        try{Intent intent=Build.VERSION.SDK_INT>=26?new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,activity.getPackageName()):new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+activity.getPackageName()));activity.startActivity(intent);}catch(ActivityNotFoundException unavailable){}
    }
}
