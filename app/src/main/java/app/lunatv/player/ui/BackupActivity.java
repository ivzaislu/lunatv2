package app.lunatv.player.ui;
import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
/** Source and settings portable backups via SAF. No filesystem paths, network fetches or plaintext temp files. */
public final class BackupActivity extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();private final Handler main=new Handler(Looper.getMainLooper());private final Set<char[]> passwords=Collections.newSetFromMap(new ConcurrentHashMap<>());
    private AppServices services;private SourceBackupService backups;private SettingsBackupService settingsBackups;private PreferenceBackupService preferenceBackups;private EpgBackupService epgBackups;private ParentalBackupService parentalBackups;private TextView status;private Button export,restore,exportSettings,restoreSettings,exportPreferences,restorePreferences,exportEpg,restoreEpg,exportParental,restoreParental;private AlertDialog dialog;private ParentalPolicyUi authorization;private Future<?> task;private boolean active,busy,stoppedJob;private long ticket;private Uri pending;private boolean exporting,settingsRestored;private int scope;
    private final BackupPickerState picker=new BackupPickerState();
    @Override protected void attachBaseContext(Context base){Locale locale=new AppearanceSettings(base.getSharedPreferences("appearance",MODE_PRIVATE)).language().locale();if(locale==null){super.attachBaseContext(base);return;}Configuration config=new Configuration(base.getResources().getConfiguration());config.setLocale(locale);config.setLayoutDirection(locale);super.attachBaseContext(base.createConfigurationContext(config));}
    @Override protected void onCreate(Bundle state){super.onCreate(state);if(state!=null){picker.restore(state.getInt("picker_request"));settingsRestored=state.getBoolean("settings_restored");if(settingsRestored)reportResult();}getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);getWindow().getDecorView().setSystemUiVisibility(5894);services=AppServices.get(this);backups=services.backups;settingsBackups=services.settingsBackups;preferenceBackups=services.preferenceBackups;epgBackups=services.epgBackups;parentalBackups=services.parentalBackups;LinearLayout root=new LinearLayout(this);root.setOrientation(1);int pad=Math.round(24*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);root.setBackgroundColor(getColor(R.color.background));TextView title=new TextView(this);title.setText(R.string.bk_title);title.setTextSize(25);title.setTextColor(getColor(R.color.accent));root.addView(title);TextView help=new TextView(this);help.setText(getString(R.string.bk_scope)+"\n\n"+getString(R.string.bk_settings_scope)+"\n\n"+getString(R.string.bk_preferences_scope)+"\n\n"+getString(R.string.bk_epg_scope)+"\n\n"+getString(R.string.bk_parental_scope));help.setTextSize(17);help.setTextColor(getColor(R.color.text_primary));ScrollView scroll=new ScrollView(this);LinearLayout content=new LinearLayout(this);content.setOrientation(1);content.addView(help);scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));export=button(content,R.string.bk_export,()->pick(true,0));restore=button(content,R.string.bk_restore,()->pick(false,0));exportSettings=button(content,R.string.bk_settings_export,()->pick(true,1));restoreSettings=button(content,R.string.bk_settings_restore,()->pick(false,1));exportPreferences=button(content,R.string.bk_preferences_export,()->pick(true,2));restorePreferences=button(content,R.string.bk_preferences_restore,()->pick(false,2));exportEpg=button(content,R.string.bk_epg_export,()->pick(true,3));restoreEpg=button(content,R.string.bk_epg_restore,()->pick(false,3));exportParental=button(content,R.string.bk_parental_export,()->pick(true,4));restoreParental=button(content,R.string.bk_parental_restore,()->pick(false,4));status=new TextView(this);status.setTextColor(getColor(R.color.accent));root.addView(status);button(root,R.string.bk_back,this::finish);setContentView(root);}
    private Button button(LinearLayout parent,int label,Runnable action){Button b=new Button(this);b.setAllCaps(false);b.setText(label);b.setOnClickListener(v->action.run());parent.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;}
    private void pick(boolean writing,int type){if(!active||busy||pending!=null||picker.pending()||dialog!=null&&dialog.isShowing()||authorization!=null&&authorization.hasOpenDialog())return;if(type==4&&!services.parental.required()){status.setText(R.string.pc_first_pin);return;}Intent intent=new Intent(writing?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(writing?"application/octet-stream":"*/*");if(writing)intent.putExtra(Intent.EXTRA_TITLE,type==4?"LunaTV-parental-rules.lunabkp":type==3?"LunaTV-epg.lunabkp":type==2?"LunaTV-preferences.lunabkp":type==1?"LunaTV-settings.lunabkp":"LunaTV-sources.lunabkp");int request=type*2+(writing?1:2);if(!picker.begin(request))return;buttons(false);try{startActivityForResult(intent,request);}catch(ActivityNotFoundException|SecurityException unavailable){picker.accept(request);buttons(true);status.setText(R.string.bk_picker_unavailable);}}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(!picker.accept(request)||isFinishing()||isDestroyed())return;if(active&&!busy)buttons(true);if(result!=RESULT_OK)return;Uri uri=data==null?null:data.getData();if(uri==null||!"content".equals(uri.getScheme())){status.setText(R.string.bk_error);return;}pending=uri;exporting=request%2==1;scope=(request-1)/2;main.post(this::handlePending);}
    private void handlePending(){if(!active||pending==null||busy)return;Uri uri=pending;boolean writing=exporting;int type=scope;pending=null;password(uri,writing,type);}
    private boolean owns(android.content.DialogInterface candidate){return active&&!busy&&!isFinishing()&&!isDestroyed()&&dialog==candidate&&dialog!=null&&dialog.isShowing();}
    private boolean claim(android.content.DialogInterface candidate){if(!owns(candidate))return false;dialog=null;return true;}
    private void guard(Runnable action){guard(action,()->{});}
    private void guard(Runnable action,Runnable declined){if(!active){declined.run();return;}if(authorization!=null)authorization.close();authorization=new ParentalPolicyUi(this,services.parental,services.parentalAccess,()->{});authorization.authorize(R.string.bk_auth,()->{if(active)action.run();else declined.run();},declined);}
    private EditText passwordField(int hint){EditText field=new EditText(this);field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});field.setSaveEnabled(false);field.setHint(hint);return field;}
    private void password(Uri uri,boolean writing,int type){if(!active)return;LinearLayout fields=new LinearLayout(this);fields.setOrientation(1);EditText pass=passwordField(R.string.bk_password),confirm=writing?passwordField(R.string.bk_confirm):null;fields.addView(pass);if(confirm!=null)fields.addView(confirm);AlertDialog current=new AlertDialog.Builder(this).setTitle(type==4?(writing?R.string.bk_parental_export:R.string.bk_parental_restore):type==3?(writing?R.string.bk_epg_export:R.string.bk_epg_restore):type==2?(writing?R.string.bk_preferences_export:R.string.bk_preferences_restore):type==1?(writing?R.string.bk_settings_export:R.string.bk_settings_restore):(writing?R.string.bk_export:R.string.bk_restore)).setMessage(R.string.bk_password_help).setView(fields).setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create();dialog=current;current.setOnDismissListener(d->{pass.getText().clear();if(confirm!=null)confirm.getText().clear();});current.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);current.show();pass.requestFocus();current.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(!owns(current))return;char[] key=ParentalAccess.take(pass),twice=confirm==null?null:ParentalAccess.take(confirm);boolean valid=BackupFile.validPassword(key)&&(twice==null||Arrays.equals(key,twice));if(twice!=null)Arrays.fill(twice,'\0');if(!valid){Arrays.fill(key,'\0');current.setMessage(getString(R.string.bk_password_invalid));return;}dialog=null;current.dismiss();passwords.add(key);if(writing)guard(()->passwordJob(uri,true,type,key),()->clearPassword(key));else passwordJob(uri,false,type,key);});}
    private void clearPassword(char[] key){synchronized(key){passwords.remove(key);Arrays.fill(key,'\0');}}
    /** A queued password belongs to the UI until the worker takes its private copy. */
    private char[] takePassword(char[] key){synchronized(key){if(!passwords.remove(key)||Thread.currentThread().isInterrupted()){Arrays.fill(key,'\0');throw new CancellationException();}char[] copy=key.clone();Arrays.fill(key,'\0');return copy;}}
    private void passwordJob(Uri uri,boolean writing,int type,char[] key){long request=begin();task=io.submit(()->{char[] secret=null;try{secret=takePassword(key);if(writing){byte[] file=type==4?parentalBackups.export(secret):type==3?epgBackups.export(secret):type==2?preferenceBackups.export(secret):type==1?settingsBackups.export(secret):backups.export(secret);try{if(Thread.currentThread().isInterrupted())throw new CancellationException();try(OutputStream output=getContentResolver().openOutputStream(uri,"wt")){if(output==null)throw new IOException();for(int offset=0;offset<file.length;offset+=8192){if(Thread.currentThread().isInterrupted())throw new CancellationException();output.write(file,offset,Math.min(8192,file.length-offset));}output.flush();if(Thread.currentThread().isInterrupted())throw new CancellationException();}}finally{Arrays.fill(file,(byte)0);}post(request,()->status.setText(R.string.bk_export_done));}else{byte[] file;try(InputStream input=getContentResolver().openInputStream(uri)){file=BackupFile.read(input);}try{if(type==4){ParentalBackupService.Preview preview=parentalBackups.inspect(file,secret);post(request,()->previewParental(preview));}else if(type==3){EpgBackupService.Preview preview=epgBackups.inspect(file,secret);post(request,()->previewEpg(preview));}else if(type==2){PreferenceBackupService.Preview preview=preferenceBackups.inspect(file,secret);post(request,()->previewPreferences(preview));}else if(type==1){SettingsBackupService.Preview preview=settingsBackups.inspect(file,secret);post(request,()->previewSettings(preview));}else{SourceBackupService.Preview preview=backups.inspect(file,secret);post(request,()->preview(preview));}}finally{Arrays.fill(file,(byte)0);}}}catch(Exception unavailable){post(request,()->status.setText(R.string.bk_error));}finally{if(secret!=null)Arrays.fill(secret,'\0');clearPassword(key);}});}
    private long begin(){busy=true;buttons(false);status.setText(R.string.bk_working);return ++ticket;}
    private void post(long request,Runnable action){main.post(()->{if(!active||request!=ticket)return;busy=false;buttons(true);action.run();});}
    private void preview(SourceBackupService.Preview preview){if(!active)return;dialog=new AlertDialog.Builder(this).setTitle(R.string.bk_preview).setMessage(getString(R.string.bk_preview_text,preview.total,preview.conflicts)).setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.bk_restore,(d,w)->{if(!claim(d))return;guard(()->{long request=begin();task=io.submit(()->{try{int[] result=backups.restore(preview);post(request,()->{status.setText(getString(R.string.bk_restore_done,result[0],result[1]));reportResult();});}catch(Exception unavailable){post(request,()->status.setText(R.string.bk_error));}});});}).create();dialog.show();}
    private void buttons(boolean enabled){export.setEnabled(enabled);restore.setEnabled(enabled);exportSettings.setEnabled(enabled);restoreSettings.setEnabled(enabled);exportPreferences.setEnabled(enabled);restorePreferences.setEnabled(enabled);exportEpg.setEnabled(enabled);restoreEpg.setEnabled(enabled);exportParental.setEnabled(enabled);restoreParental.setEnabled(enabled);}
    private void reportResult(){setResult(RESULT_OK,new Intent().putExtra("settings_restored",settingsRestored));}
    private void previewParental(ParentalBackupService.Preview preview){
        if(!active)return;
        if(!services.parental.required()){status.setText(R.string.pc_first_pin);return;}
        dialog=new AlertDialog.Builder(this).setTitle(R.string.bk_parental_restore)
            .setMessage(getString(R.string.bk_parental_preview,preview.rules))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.bk_parental_restore,(d,w)->{
                if(!claim(d))return;
                settingsRestored=true;reportResult();
                if(authorization!=null)authorization.close();
                authorization=new ParentalPolicyUi(this,services.parental,services.parentalAccess,()->status.setText(R.string.bk_parental_done));
                authorization.importRestrictions(getString(R.string.bk_parental_pin),current->parentalBackups.merge(preview,current));
            }).create();dialog.show();
    }
    private void previewEpg(EpgBackupService.Preview preview){
        if(!active)return;
        dialog=new AlertDialog.Builder(this).setTitle(R.string.bk_epg_restore)
            .setMessage(getString(R.string.bk_epg_preview,preview.feeds,preview.bindings))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.bk_epg_restore,(d,w)->{if(!claim(d))return;guard(()->{
                settingsRestored=true;reportResult();
                long request=begin();task=io.submit(()->{try{
                    int[] result=epgBackups.restore(preview);
                    post(request,()->status.setText(getString(R.string.bk_epg_done,result[0],result[1],result[2],result[3])));
                }catch(Exception failure){post(request,()->status.setText(R.string.bk_error));}});
            });}).create();dialog.show();
    }
    private void previewPreferences(PreferenceBackupService.Preview preview){
        if(!active)return;
        dialog=new AlertDialog.Builder(this).setTitle(R.string.bk_preferences_restore)
            .setMessage(getString(R.string.bk_preferences_preview,preview.total,preview.eligible))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.bk_preferences_restore,(d,w)->{if(!claim(d))return;guard(()->{
                settingsRestored=true;reportResult();
                long request=begin();task=io.submit(()->{try{
                    int[] result=preferenceBackups.restore(preview);
                    post(request,()->status.setText(getString(R.string.bk_preferences_done,result[0],result[1])));
                }catch(Exception failure){post(request,()->status.setText(R.string.bk_error));}});
            });}).create();dialog.show();
    }
    private void previewSettings(SettingsBackupService.Preview preview){
        if(!active)return;
        dialog=new AlertDialog.Builder(this).setTitle(R.string.bk_settings_restore)
            .setMessage(getString(R.string.bk_settings_preview,preview.count))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.bk_settings_restore,(d,w)->{if(!claim(d))return;guard(()->{
                // A confirmed restore can commit immediately before stop; always request reload on return.
                settingsRestored=true;reportResult();
                long request=begin();
                task=io.submit(()->{try{
                    int count=settingsBackups.restore(preview);
                    post(request,()->{settingsRestored=true;reportResult();status.setText(getString(R.string.bk_settings_done,count));});
                }catch(SettingsBackupService.IncompleteRestoreException failure){
                    post(request,()->{settingsRestored=true;reportResult();status.setText(R.string.bk_settings_incomplete);});
                }catch(Exception failure){post(request,()->status.setText(R.string.bk_error));}});
            });}).create();dialog.show();
    }
    @Override protected void onStart(){super.onStart();active=!isFinishing();if(stoppedJob){status.setText(R.string.bk_stopped);stoppedJob=false;}buttons(active&&!picker.pending());}
    @Override protected void onSaveInstanceState(Bundle state){state.putInt("picker_request",picker.saved());state.putBoolean("settings_restored",settingsRestored);super.onSaveInstanceState(state);}
    @Override protected void onResume(){super.onResume();handlePending();}
    private void stopScreen(){
        active=false;ticket++;if(busy)stoppedJob=true;busy=false;
        if(task!=null)task.cancel(true);for(char[] key:passwords)clearPassword(key);
        if(dialog!=null)dialog.dismiss();dialog=null;pending=null;
        if(authorization!=null)authorization.close();authorization=null;buttons(false);
    }
    @Override public void finish(){stopScreen();super.finish();}
    @Override protected void onStop(){stopScreen();super.onStop();}
    @Override protected void onDestroy(){io.shutdownNow();super.onDestroy();}
}
