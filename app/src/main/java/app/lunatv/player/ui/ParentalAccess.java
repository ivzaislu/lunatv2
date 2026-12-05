package app.lunatv.player.ui;
import android.app.*;
import android.os.*;
import android.text.*;
import android.view.WindowManager;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.ParentalService;
import java.util.*;
import java.util.concurrent.*;
/** One PIN prompt per Activity; its two multiview controllers share the same screen grant. */
public final class ParentalAccess {
    private static final class Pending {final Object consumer;final Runnable yes,no;Pending(Object consumer,Runnable yes,Runnable no){this.consumer=consumer;this.yes=yes;this.no=no;}}
    private static final class Owner {final Object token=new Object();final List<Pending> pending=new ArrayList<>();AlertDialog dialog;Future<?> verification;volatile char[] checking;boolean retired,busy;}
    private final Map<Activity,Owner> owners=new WeakHashMap<>();private final Set<Activity> stopped=Collections.newSetFromMap(new WeakHashMap<>());private final ParentalService service;private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    public ParentalAccess(Application app,ParentalService service){this.service=service;app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks(){public void onActivityCreated(Activity a,Bundle b){}public void onActivityStarted(Activity a){stopped.remove(a);}public void onActivityResumed(Activity a){}public void onActivityPaused(Activity a){}public void onActivitySaveInstanceState(Activity a,Bundle b){}public void onActivityStopped(Activity a){stopped.add(a);close(a);}public void onActivityDestroyed(Activity a){stopped.remove(a);close(a);}});}
    public void execute(Runnable work){worker.execute(work);}
    public Object token(Activity activity){Owner owner=owners.get(activity);if(owner==null){owner=new Owner();owners.put(activity,owner);}return owner.token;}
    public boolean allowed(Activity activity){Owner owner=owners.get(activity);return !stopped.contains(activity)&&(!service.required()||owner!=null&&service.allowed(owner.token));}
    public static EditText pin(Activity activity,int hint){EditText field=new EditText(activity);field.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8)});field.setHint(hint);field.setSaveEnabled(false);return field;}
    public static char[] take(EditText field){char[] pin=new char[field.length()];TextUtils.getChars(field.getText(),0,pin.length,pin,0);field.getText().clear();return pin;}
    public static String message(Activity activity,ParentalService.Check result){switch(result.status){case OK:return activity.getString(R.string.pc_saved);case WRONG:return activity.getString(R.string.pc_wrong);case WAIT:return activity.getString(R.string.pc_wait,(result.waitMs+999)/1000);case INVALID:return activity.getString(R.string.pc_invalid);default:return activity.getString(R.string.pc_unavailable);}}
    public void request(Activity activity,Runnable yes,Runnable no){request(activity,new Object(),yes,no);}
    public void request(Activity activity,Object consumer,Runnable yes,Runnable no){
        if(stopped.contains(activity)||activity.isFinishing()||activity.isDestroyed()){no.run();return;}if(allowed(activity)){yes.run();return;}
        Owner owner=owners.get(activity);if(owner==null){owner=new Owner();owners.put(activity,owner);}Owner current=owner;current.pending.removeIf(p->p.consumer==consumer);current.pending.add(new Pending(consumer,yes,no));if(current.dialog!=null)return;
        EditText field=pin(activity,R.string.pc_pin);AlertDialog dialog=new AlertDialog.Builder(activity).setTitle(R.string.settings_parental).setMessage(R.string.pc_prompt).setView(field).setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,(d,w)->cancel(activity,current,d)).create();current.dialog=dialog;dialog.setOnDismissListener(d->field.getText().clear());dialog.setOnCancelListener(d->cancel(activity,current,d));
        dialog.show();dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);field.requestFocus();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(current.busy||current.retired||owners.get(activity)!=current||current.dialog!=dialog||!dialog.isShowing()||stopped.contains(activity)||activity.isFinishing()||activity.isDestroyed())return;current.busy=true;char[] pin=take(field);current.checking=pin;dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);dialog.setMessage(activity.getString(R.string.pc_working));
            current.verification=worker.submit(()->{ParentalService.Check result;try{result=service.verify(pin,current.token);}finally{Arrays.fill(pin,'\0');current.checking=null;}main.post(()->{if(current.retired||owners.get(activity)!=current||current.dialog!=dialog||activity.isFinishing()||activity.isDestroyed())return;if(!dialog.isShowing()){cancel(activity,current,dialog);return;}current.busy=false;dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                if(result.status==ParentalService.Status.OK&&(!service.required()||service.grant(current.token,result))){List<Pending> pending=new ArrayList<>(current.pending);current.pending.clear();current.dialog=null;dialog.dismiss();for(Pending action:pending)action.yes.run();}
                else dialog.setMessage(result.status==ParentalService.Status.OK?activity.getString(R.string.pc_prompt):message(activity,result));
            });});
        });
    }
    /** Superseded playback has no yes/no callback; other panes keep their request. UI thread only. */
    public void withdraw(Activity activity,Object consumer){Owner owner=owners.get(activity);if(owner==null)return;boolean removed=owner.pending.removeIf(p->p.consumer==consumer);if(removed&&owner.pending.isEmpty())close(activity);}
    private void cancel(Activity activity,Owner owner,android.content.DialogInterface candidate){
        if(owner.retired||owners.get(activity)!=owner||owner.dialog!=candidate)return;
        owner.retired=true;char[] checking=owner.checking;owner.checking=null;if(checking!=null)Arrays.fill(checking,'\0');if(owner.verification!=null)owner.verification.cancel(true);if(owners.get(activity)==owner)owners.remove(activity);service.leave(owner.token);List<Pending> pending=new ArrayList<>(owner.pending);owner.pending.clear();owner.dialog=null;for(Pending action:pending)action.no.run();}
    private void close(Activity activity){Owner owner=owners.remove(activity);if(owner==null)return;owner.retired=true;char[] checking=owner.checking;owner.checking=null;if(checking!=null)Arrays.fill(checking,'\0');if(owner.verification!=null)owner.verification.cancel(true);service.leave(owner.token);if(owner.dialog!=null)owner.dialog.dismiss();owner.pending.clear();owner.dialog=null;}
}
