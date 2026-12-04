package app.lunatv.player.ui;
import android.app.*;
import android.os.*;
import android.view.WindowManager;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.ParentalService;
import java.util.*;
/** PIN management always requires the old PIN, regardless of a video grant. */
public final class ParentalSettingsPanel {
    private final Activity activity;private final SettingsPanel panel;private final ParentalService service;private final ParentalAccess access;private final ParentalPolicyUi policyUi;private AlertDialog dialog;private boolean active=true,busy;
    public ParentalSettingsPanel(Activity activity,SettingsPanel panel,ParentalService service,ParentalAccess access){this.activity=activity;this.panel=panel;this.service=service;this.access=access;policyUi=new ParentalPolicyUi(activity,service,access,panel::refresh);}
    private SettingsPanel.Row row(int title,Runnable action){return new SettingsPanel.Row(activity.getString(title),null,action);}
    public void open(){java.util.function.Supplier<List<SettingsPanel.Row>> rows=()->{List<SettingsPanel.Row> result=new ArrayList<>();result.add(row(service.required()?R.string.pc_change:R.string.pc_create,()->edit(false)));if(service.required()){result.add(new SettingsPanel.Row(activity.getString(R.string.pc_mode),activity.getString(ParentalPolicyUi.modeLabel(service.policy().mode)),policyUi::mode));result.add(row(R.string.pc_rules_list,()->policyUi.rules(0)));result.add(row(R.string.pc_remove,()->edit(true)));result.add(row(R.string.pc_lock,()->{service.lock();DvrUi.toast(activity,R.string.pc_locked);}));}result.add(row(R.string.pc_help,()->{dialog=new AlertDialog.Builder(activity).setTitle(R.string.settings_parental).setMessage(R.string.pc_help_text).setPositiveButton(android.R.string.ok,null).create();dialog.show();}));return result;};if(panel.isOpen())panel.push(activity.getString(R.string.settings_parental),rows);else panel.open(activity.getString(R.string.settings_parental),rows);}
    private void edit(boolean remove){if(!active)return;boolean existing=service.required();LinearLayout fields=new LinearLayout(activity);fields.setOrientation(1);EditText old=existing?ParentalAccess.pin(activity,R.string.pc_old):null,pin=remove?null:ParentalAccess.pin(activity,R.string.pc_new),confirm=remove?null:ParentalAccess.pin(activity,R.string.pc_confirm);if(old!=null)fields.addView(old);if(pin!=null){fields.addView(pin);fields.addView(confirm);}
        AlertDialog current=new AlertDialog.Builder(activity).setTitle(remove?R.string.pc_remove:existing?R.string.pc_change:R.string.pc_create).setMessage(R.string.pc_rules).setView(fields).setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create();dialog=current;current.setOnDismissListener(d->{if(old!=null)old.getText().clear();if(pin!=null){pin.getText().clear();confirm.getText().clear();}});current.show();current.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        current.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(!active||busy)return;busy=true;char[] previous=old==null?null:ParentalAccess.take(old),next=pin==null?null:ParentalAccess.take(pin),twice=confirm==null?null:ParentalAccess.take(confirm);current.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);current.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);current.setCancelable(false);current.setMessage(activity.getString(R.string.pc_working));
            access.execute(()->{ParentalService.Check result;try{result=remove?service.remove(previous):service.setPin(previous,next,twice);}finally{if(previous!=null)Arrays.fill(previous,'\0');if(next!=null)Arrays.fill(next,'\0');if(twice!=null)Arrays.fill(twice,'\0');}activity.runOnUiThread(()->{if(!active||activity.isFinishing()||activity.isDestroyed())return;busy=false;current.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);current.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);current.setCancelable(true);if(result.status==ParentalService.Status.OK){current.dismiss();panel.refresh();DvrUi.toast(activity,R.string.pc_saved);}else current.setMessage(ParentalAccess.message(activity,result));});});
        });
    }
    public void close(){active=false;policyUi.close();if(dialog!=null)dialog.dismiss();}
}
