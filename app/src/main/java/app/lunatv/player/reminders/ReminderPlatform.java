package app.lunatv.player.reminders;
import android.app.*;
import android.content.*;
import android.os.Build;
import android.net.Uri;
import android.content.pm.PackageManager;
import app.lunatv.player.R;
import app.lunatv.player.model.ProgrammeReminder;
import app.lunatv.player.ui.RemindersActivity;
public final class ReminderPlatform {
    public static final String CHANNEL="programme_reminders";
    private ReminderPlatform(){}
    private static Context localized(Context base){java.util.Locale locale=new app.lunatv.player.data.AppearanceSettings(base.getSharedPreferences("appearance",0)).language().locale();if(locale==null)return base;android.content.res.Configuration config=new android.content.res.Configuration(base.getResources().getConfiguration());config.setLocale(locale);return base.createConfigurationContext(config);}
    public static void channel(Context context){context=localized(context);if(Build.VERSION.SDK_INT>=26)context.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,context.getString(R.string.rm_title),NotificationManager.IMPORTANCE_DEFAULT));}
    public static boolean visible(Context context){channel(context);if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return false;NotificationManager manager=context.getSystemService(NotificationManager.class);return manager!=null&&manager.areNotificationsEnabled()&&(Build.VERSION.SDK_INT<26||manager.getNotificationChannel(CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE);}
    public static PendingIntent open(Context context,String id){return PendingIntent.getActivity(context,0,new Intent(context,RemindersActivity.class).setData(Uri.parse("lunatv-reminder://open/"+id)).putExtra("selected",id),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    public static boolean post(Context context,ProgrammeReminder row){
        context=localized(context);if(!visible(context))return false;Notification.Builder builder=Build.VERSION.SDK_INT>=26?new Notification.Builder(context,CHANNEL):new Notification.Builder(context);
        java.text.DateFormat format=java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT,context.getResources().getConfiguration().getLocales().get(0));
        builder.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(row.title).setContentText(row.channel+" · "+format.format(new java.util.Date(row.start))).setContentIntent(open(context,row.id)).setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_REMINDER);
        if(Build.VERSION.SDK_INT>=26)builder.setTimeoutAfter(Math.max(1000,row.end-System.currentTimeMillis()));
        context.getSystemService(NotificationManager.class).notify(row.id,0,builder.build());return true;
    }
    public static void withdraw(Context context,String id){context.getSystemService(NotificationManager.class).cancel(id,0);}
}
