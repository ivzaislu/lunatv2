package app.lunatv.player.ui;
import android.app.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.reminders.ReminderPlatform;
import app.lunatv.player.recording.DvrAlarmScheduler;
import java.util.*;
public final class ReminderSettingsPanel {
    private final Activity activity;private final SettingsPanel panel;private final ReminderSettings settings;private final Runnable changed,open;private final SettingsDialog dialogs;private boolean active=true;
    public ReminderSettingsPanel(Activity a,SettingsPanel p,ReminderSettings s,Runnable c,Runnable o){activity=a;panel=p;settings=s;changed=c;open=o;dialogs=new SettingsDialog(panel);}
    private SettingsPanel.Row row(int title,String detail,Runnable action){return new SettingsPanel.Row(activity.getString(title),detail,action);}
    public void open(){java.util.function.Supplier<List<SettingsPanel.Row>> rows=()->{List<SettingsPanel.Row> list=new ArrayList<>();if(open!=null)list.add(row(R.string.rm_list,null,open));
        list.add(row(R.string.rm_enabled,activity.getString(settings.enabled()?R.string.player_afr_on:R.string.player_afr_off),()->{boolean next=!settings.enabled();Runnable apply=()->{if(active){settings.setEnabled(next);panel.refresh();changed.run();}};if(!next){dialogs.show(new AlertDialog.Builder(activity).setMessage(R.string.rm_disable_confirm).setPositiveButton(android.R.string.ok,(d,w)->{if(dialogs.take(d))apply.run();}).setNegativeButton(android.R.string.cancel,null).create());}else apply.run();}));
        list.add(row(R.string.rm_before,activity.getString(R.string.timeshift_minutes,settings.minutes()),()->{int[] minutes={0,1,5,10};String[] labels=new String[4];for(int i=0;i<4;i++)labels[i]=activity.getString(R.string.timeshift_minutes,minutes[i]);dialogs.show(new AlertDialog.Builder(activity).setTitle(R.string.rm_before).setItems(labels,(d,index)->{if(dialogs.take(d)&&active){settings.setMinutes(minutes[index]);panel.refresh();changed.run();}}).setNegativeButton(android.R.string.cancel,null).create());}));
        list.add(row(R.string.rm_exact,activity.getString(DvrAlarmScheduler.exact(activity)?R.string.player_afr_on:R.string.player_afr_off),()->DvrAlarmScheduler.request(activity)));
        list.add(row(R.string.dvr_notifications,activity.getString(ReminderPlatform.visible(activity)?R.string.player_afr_on:R.string.player_afr_off),()->app.lunatv.player.recording.DvrPlatform.notificationSettings(activity)));
        list.add(row(R.string.rm_help,null,()->{dialogs.show(new AlertDialog.Builder(activity).setTitle(R.string.rm_title).setMessage(R.string.rm_help_text).setPositiveButton(android.R.string.ok,null).create());}));return list;};if(panel.isOpen())panel.push(activity.getString(R.string.rm_title),rows);else panel.open(activity.getString(R.string.rm_title),rows);}
    public void close(){active=false;dialogs.close();}
}
