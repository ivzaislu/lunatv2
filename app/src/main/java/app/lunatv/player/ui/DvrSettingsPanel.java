package app.lunatv.player.ui;
import android.app.*;
import app.lunatv.player.R;
import app.lunatv.player.data.DvrSettings;
import java.util.*;
import java.util.function.IntConsumer;
/** Native shared settings UI; both entry points edit the same process-owned preferences. */
public final class DvrSettingsPanel {
    private final Activity activity;private final SettingsPanel panel;private final DvrSettings settings;private final Runnable changed;private final SettingsDialog dialogs;private boolean active=true;
    private final Runnable library;
    public DvrSettingsPanel(Activity a,SettingsPanel panel,DvrSettings settings,Runnable changed){this(a,panel,settings,changed,null);}
    public DvrSettingsPanel(Activity a,SettingsPanel panel,DvrSettings settings,Runnable changed,Runnable library){activity=a;this.panel=panel;this.settings=settings;this.changed=changed;this.library=library;dialogs=new SettingsDialog(panel);}
    private String text(int id){return activity.getString(id);}
    private SettingsPanel.Row row(int title,String detail,Runnable action){return new SettingsPanel.Row(text(title),detail,action);}
    public void open(){
        java.util.function.Supplier<List<SettingsPanel.Row>> rows=()->{List<SettingsPanel.Row> result=new ArrayList<>(Arrays.asList(
            row(R.string.dvr_enabled,text(settings.enabled()?R.string.player_afr_on:R.string.player_afr_off),()->choice(R.string.dvr_enabled,new String[]{text(R.string.player_afr_off),text(R.string.player_afr_on)},settings.enabled()?1:0,which->{Runnable apply=()->settings.setEnabled(which==1);if(which==0&&settings.enabled())confirm(R.string.dvr_disable_confirm,apply);else apply(apply);})),
            row(R.string.dvr_quota,settings.gigabytes()+" GiB",()->{int[] values={4,8,16,32};choice(R.string.dvr_quota,new String[]{"4 GiB","8 GiB","16 GiB","32 GiB"},Arrays.binarySearch(values,settings.gigabytes()),which->{Runnable apply=()->settings.setGigabytes(values[which]);if(values[which]<settings.gigabytes())confirm(R.string.dvr_quota_confirm,apply);else apply(apply);});}),
            row(R.string.dvr_before,activity.getString(R.string.timeshift_minutes,settings.beforeMinutes()),()->padding(true)),
            row(R.string.dvr_after,activity.getString(R.string.timeshift_minutes,settings.afterMinutes()),()->padding(false)),
            row(R.string.dvr_resume,text(settings.resume()?R.string.player_afr_on:R.string.player_afr_off),()->choice(R.string.dvr_resume,new String[]{text(R.string.player_afr_off),text(R.string.player_afr_on)},settings.resume()?1:0,which->apply(()->settings.setResume(which==1)))),
            row(R.string.dvr_exact,text(app.lunatv.player.recording.DvrAlarmScheduler.exact(activity)?R.string.player_afr_on:R.string.player_afr_off),()->app.lunatv.player.recording.DvrAlarmScheduler.request(activity)),
            row(R.string.dvr_notifications,text(app.lunatv.player.recording.DvrPlatform.notifications(activity)?R.string.player_afr_on:R.string.player_afr_off),()->app.lunatv.player.recording.DvrPlatform.notificationSettings(activity)),
            row(R.string.dvr_help,text(R.string.dvr_foreground_only),()->{dialogs.show(new AlertDialog.Builder(activity).setTitle(R.string.dvr_help).setMessage(R.string.dvr_support).setPositiveButton(android.R.string.ok,null).create());})));if(library!=null)result.add(0,row(R.string.dvr_library,null,library));return result;};
        if(panel.isOpen())panel.push(text(R.string.dvr_title),rows);else panel.open(text(R.string.dvr_title),rows);
    }
    private void choice(int title,String[] names,int selected,IntConsumer change){panel.push(text(title),()->{List<SettingsPanel.Row> rows=new ArrayList<>();for(int i=0;i<names.length;i++){int index=i;rows.add(new SettingsPanel.Row(names[i],i==selected?text(R.string.settings_selected):null,()->{if(active)change.accept(index);}));}return rows;},selected);}
    private void padding(boolean before){int[] values=new int[31];String[] names=new String[values.length];for(int i=0;i<values.length;i++){values[i]=i;names[i]=activity.getString(R.string.timeshift_minutes,i);}choice(before?R.string.dvr_before:R.string.dvr_after,names,before?settings.beforeMinutes():settings.afterMinutes(),index->apply(()->{if(before)settings.setBeforeMinutes(values[index]);else settings.setAfterMinutes(values[index]);}));}
    private void apply(Runnable update){if(!active)return;update.run();panel.back();panel.refresh();changed.run();}
    private void confirm(int message,Runnable update){dialogs.show(new AlertDialog.Builder(activity).setTitle(R.string.dvr_title).setMessage(message).setPositiveButton(android.R.string.ok,(d,w)->{if(dialogs.take(d))apply(update);}).setNegativeButton(android.R.string.cancel,null).create());}
    public void close(){active=false;dialogs.close();}
}
