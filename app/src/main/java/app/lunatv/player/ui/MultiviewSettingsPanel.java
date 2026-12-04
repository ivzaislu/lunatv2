package app.lunatv.player.ui;
import android.app.*;
import app.lunatv.player.R;
import app.lunatv.player.data.MultiviewSettings;
import java.util.*;
/** Shared native settings entry, available with or without active streams. */
public final class MultiviewSettingsPanel {
    private final Activity activity;private final SettingsPanel panel;private final MultiviewSettings settings;private final Runnable changed,open;private AlertDialog dialog;private boolean active=true;
    public MultiviewSettingsPanel(Activity activity,SettingsPanel panel,MultiviewSettings settings,Runnable changed,Runnable open){this.activity=activity;this.panel=panel;this.settings=settings;this.changed=changed;this.open=open;}
    private SettingsPanel.Row row(int title,String detail,Runnable action){return new SettingsPanel.Row(activity.getString(title),detail,action);}
    public void open(){java.util.function.Supplier<List<SettingsPanel.Row>> rows=()->{
        List<SettingsPanel.Row> list=new ArrayList<>();if(open!=null)list.add(row(R.string.mv_open,null,open));
        list.add(row(R.string.mv_enabled,activity.getString(settings.enabled()?R.string.player_afr_on:R.string.player_afr_off),()->confirm(()->settings.setEnabled(!settings.enabled()))));
        list.add(row(R.string.mv_quality,settings.quality()==MultiviewSettings.Quality.SMALL?"360p · 1 Mb/s":"720p · 3 Mb/s",()->{dialog=new AlertDialog.Builder(activity).setTitle(R.string.mv_quality).setSingleChoiceItems(new String[]{"360p · 1 Mb/s","720p · 3 Mb/s"},settings.quality().ordinal(),(d,index)->{d.dismiss();MultiviewSettings.Quality value=MultiviewSettings.Quality.values()[index];if(value!=settings.quality())confirm(()->settings.setQuality(value));}).setNegativeButton(android.R.string.cancel,null).create();dialog.show();}));
        list.add(row(R.string.mv_help,null,()->{dialog=new AlertDialog.Builder(activity).setTitle(R.string.mv_title).setMessage(R.string.mv_help_text).setPositiveButton(android.R.string.ok,null).create();dialog.show();}));return list;
    };if(panel.isOpen())panel.push(activity.getString(R.string.mv_title),rows);else panel.open(activity.getString(R.string.mv_title),rows);}
    private void confirm(Runnable apply){dialog=new AlertDialog.Builder(activity).setTitle(R.string.mv_title).setMessage(R.string.mv_change_confirm).setPositiveButton(android.R.string.ok,(d,w)->{if(!active)return;apply.run();panel.refresh();changed.run();}).setNegativeButton(android.R.string.cancel,null).create();dialog.show();}
    public void close(){active=false;if(dialog!=null)dialog.dismiss();}
}
