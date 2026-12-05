package app.lunatv.player.ui;
import android.app.*;
import app.lunatv.player.recording.DvrPlatform;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import androidx.media3.common.util.UnstableApi;
import java.util.*;
import java.util.concurrent.*;
@UnstableApi
public final class DvrActivity extends Activity {
    private AppServices services;private DvrService jobs;private final Handler handler=new Handler(Looper.getMainLooper());private final ExecutorService io=Executors.newSingleThreadExecutor();
    private volatile boolean active;private volatile long epoch;private volatile String ownedId;private volatile String submittedId;
    private static final int NO_NOTIFICATION_ACTION=0,RECORD_AFTER_PERMISSION=1,PROGRAMME_AFTER_PERMISSION=2;
    private int notificationAction;
    private String source,key,selectedId;private int offset;private long request;private boolean loading,busy,loadFailed,ownedRunning,epgHandled,requestingNotifications,requestingExact;
    private List<DvrJob> rows=Collections.emptyList();private ArrayAdapter<String> adapter;private ListView list;private TextView detail,status;private Button play,cancel,delete,next,previous;private SettingsPanel settings;private DvrSettingsPanel settingsUi;private AlertDialog dialog;
    public static Intent intent(Context context,StoredChannel channel){Intent intent=new Intent(context,DvrActivity.class);if(channel!=null)intent.putExtra("source",channel.sourceId).putExtra("key",channel.key);return intent;}
    public static Intent programmeIntent(Context context,StoredChannel channel,EpgProgramme programme){return intent(context,channel).putExtra("epg",true).putExtra("epg_start",programme.startMillis).putExtra("epg_end",programme.endMillis).putExtra("epg_title",programme.title);}
    protected void attachBaseContext(Context base){super.attachBaseContext(DvrUi.localized(base));}
    protected void onCreate(Bundle state){super.onCreate(state);services=AppServices.get(this);jobs=services.dvr;source=getIntent().getStringExtra("source");key=getIntent().getStringExtra("key");if(state!=null){offset=state.getInt("offset");selectedId=state.getString("selected");epgHandled=state.getBoolean("epg_handled");requestingExact=state.getBoolean("exact_pending");requestingNotifications=state.getBoolean("notifications_pending");notificationAction=state.getInt("notification_action");if(notificationAction<NO_NOTIFICATION_ACTION||notificationAction>PROGRAMME_AFTER_PERMISSION)notificationAction=NO_NOTIFICATION_ACTION;}
        LinearLayout root=DvrUi.root(this);DvrUi.label(this,root).setText(R.string.dvr_title);DvrUi.label(this,root).setText(R.string.dvr_foreground_only);status=DvrUi.label(this,root);
        list=new ListView(this);adapter=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,new ArrayList<>());list.setAdapter(adapter);root.addView(list,new LinearLayout.LayoutParams(-1,0,1));detail=DvrUi.label(this,root);detail.setMaxLines(5);
        list.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onNothingSelected(android.widget.AdapterView<?> p){}public void onItemSelected(android.widget.AdapterView<?> p,View v,int position,long id){if(active&&position>=0&&position<rows.size()){selectedId=rows.get(position).id;update();}}});list.setOnItemClickListener((p,v,position,id)->{if(!active||position<0||position>=rows.size())return;selectedId=rows.get(position).id;update();if(play.isEnabled())play.requestFocus();});
        LinearLayout actions=new LinearLayout(this);root.addView(actions);DvrUi.button(this,actions,R.string.dvr_record_now,this::recordNow);play=DvrUi.button(this,actions,R.string.dvr_play,this::play);cancel=DvrUi.button(this,actions,R.string.dvr_cancel,()->mutate(false));delete=DvrUi.button(this,actions,R.string.dvr_delete,()->mutate(true));
        DvrUi.button(this,actions,R.string.player_settings,()->{if(!active)return;if(settingsUi!=null)settingsUi.close();settingsUi=new DvrSettingsPanel(this,settings,services.dvrSettings,this::load);settingsUi.open();});
        LinearLayout pages=new LinearLayout(this);root.addView(pages);previous=DvrUi.button(this,pages,R.string.player_previous,()->{offset=Math.max(0,offset-100);reload();});next=DvrUi.button(this,pages,R.string.player_next,()->{offset=Math.min(900,offset+100);reload();});DvrUi.button(this,pages,R.string.dvr_refresh,this::reload);DvrUi.button(this,pages,R.string.dvr_back,this::leave);
        FrameLayout screen=new FrameLayout(this);screen.addView(root);settings=new SettingsPanel(this,screen,root,()->{});setContentView(screen);list.requestFocus();update();
    }
    private DvrJob selected(){for(DvrJob row:rows)if(row.id.equals(selectedId))return row;return null;}
    private long beginDialog(){if(dialog!=null)dialog.dismiss();dialog=null;return epoch;}
    private boolean currentDialog(DialogInterface current,long lifetime){return active&&!busy&&!loadFailed&&epoch==lifetime&&dialog==current&&dialog.isShowing();}
    private void update(){DvrJob row=selected();detail.setText(row==null?getString(R.string.dvr_empty):DvrUi.details(this,row));play.setEnabled(active&&!busy&&!loadFailed&&row!=null&&row.state==DvrJob.State.COMPLETED);cancel.setEnabled(active&&!busy&&!loadFailed&&row!=null&&!row.terminal());delete.setEnabled(active&&!busy&&!loadFailed&&row!=null&&row.terminal());previous.setEnabled(offset>0);next.setEnabled(rows.size()==100&&offset<900);}
    private void load(){if(!active||loading)return;loading=true;long ticket=++request,lifetime=epoch;int page=offset;io.execute(()->{try{List<DvrJob> result=jobs.list(100,page);String owner=ownedId;DvrJob own=owner==null?null:jobs.get(owner);handler.post(()->{if(!active||epoch!=lifetime||ticket!=request)return;loading=false;loadFailed=false;if(Objects.equals(owner,ownedId))ownedRunning=own!=null&&!own.terminal();List<DvrJob> previousRows=rows;rows=result;List<String> labels=new ArrayList<>();for(DvrJob row:rows)labels.add(getString(DvrUi.state(row.state))+" · "+row.title);boolean changed=adapter.getCount()!=labels.size();for(int i=0;!changed&&i<labels.size();i++)changed=!labels.get(i).equals(adapter.getItem(i))||!rows.get(i).id.equals(previousRows.get(i).id);if(changed){adapter.clear();adapter.addAll(labels);adapter.notifyDataSetChanged();}int index=0;for(int i=0;i<rows.size();i++)if(rows.get(i).id.equals(selectedId))index=i;if(!rows.isEmpty()){selectedId=rows.get(index).id;if(changed)list.setSelection(index);}status.setText(rows.isEmpty()?R.string.dvr_empty:R.string.dvr_library);update();});}catch(RuntimeException failure){handler.post(()->{if(active&&epoch==lifetime&&ticket==request){loading=false;loadFailed=true;status.setText(R.string.load_failed);update();}});}});}
    private void reload(){request++;loading=false;load();}
    private boolean notifications(){return notifications(false);}
    private boolean notifications(boolean programme){
        if(DvrPlatform.notifications(this))return true;
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED&&!requestingNotifications){notificationAction=programme?PROGRAMME_AFTER_PERMISSION:RECORD_AFTER_PERMISSION;requestingNotifications=true;requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},301);}
        else DvrUi.toast(this,R.string.dvr_notifications_needed);return false;
    }
    public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){super.onRequestPermissionsResult(code,permissions,grants);if(code!=301)return;boolean requested=requestingNotifications;requestingNotifications=false;if(!requested)return;
        if(DvrPlatform.notifications(this)){continueAfterNotifications();}
        else{notificationAction=NO_NOTIFICATION_ACTION;epgHandled=true;if(active)DvrUi.toast(this,R.string.dvr_notifications_needed);}
    }
    private void continueAfterNotifications(){
        if(!active||requestingNotifications||notificationAction==NO_NOTIFICATION_ACTION)return;
        int action=notificationAction;notificationAction=NO_NOTIFICATION_ACTION;
        if(action==PROGRAMME_AFTER_PERMISSION){epgHandled=false;offerProgramme();}else recordNow();
    }
    private void offerProgramme(){
        if(!active||epgHandled)return;
        if(!services.dvrSettings.enabled()){epgHandled=true;DvrUi.toast(this,R.string.dvr_enable_needed);return;}
        long start=getIntent().getLongExtra("epg_start",0),end=getIntent().getLongExtra("epg_end",0),now=System.currentTimeMillis();
        if(end<=now){epgHandled=true;DvrUi.toast(this,R.string.dvr_future_pending);return;}
        if(!notifications(true))return;
        if(start>now&&!app.lunatv.player.recording.DvrAlarmScheduler.exact(this)){DvrUi.toast(this,R.string.dvr_exact_needed);if(!requestingExact){requestingExact=true;app.lunatv.player.recording.DvrAlarmScheduler.request(this);}return;}epgHandled=true;
        long dialogEpoch=beginDialog();dialog=new AlertDialog.Builder(this).setTitle(getIntent().getStringExtra("epg_title")).setMessage(R.string.dvr_epg_confirm).setPositiveButton(android.R.string.ok,(d,w)->{if(currentDialog(d,dialogEpoch))startJob(start,end,getIntent().getStringExtra("epg_title"),0);}).setNegativeButton(android.R.string.cancel,null).create();dialog.show();
    }
    private void recordNow(){if(!active||busy)return;if(source==null||key==null){DvrUi.toast(this,R.string.dvr_choose_channel);return;}if(!services.dvrSettings.enabled()){DvrUi.toast(this,R.string.dvr_enable_needed);return;}
        if(!notifications())return;String[] durations={getString(R.string.timeshift_minutes,10),getString(R.string.timeshift_minutes,30),getString(R.string.timeshift_minutes,60)};int[] minutes={10,30,60};long dialogEpoch=beginDialog();dialog=new AlertDialog.Builder(this).setTitle(R.string.dvr_record_now).setMessage(R.string.dvr_foreground_only).setPositiveButton(android.R.string.ok,(d,w)->{if(!currentDialog(d,dialogEpoch))return;long choiceEpoch=beginDialog();dialog=new AlertDialog.Builder(this).setTitle(R.string.dvr_record_now).setItems(durations,(v,index)->{if(currentDialog(v,choiceEpoch))startRecording(minutes[index]);}).create();dialog.show();}).setNegativeButton(android.R.string.cancel,null).create();dialog.show();
    }
    private void startRecording(int minutes){startJob(0,0,null,minutes);}
    private void startJob(long programmeStart,long programmeEnd,String title,int minutes){if(!active||busy||loadFailed)return;if(!notifications(programmeEnd>0)){if(programmeEnd>0)epgHandled=false;return;}if(programmeStart>System.currentTimeMillis()&&!app.lunatv.player.recording.DvrAlarmScheduler.exact(this)){epgHandled=false;DvrUi.toast(this,R.string.dvr_exact_needed);if(!requestingExact){requestingExact=true;app.lunatv.player.recording.DvrAlarmScheduler.request(this);}return;}busy=true;update();long lifetime=epoch;io.execute(()->{try{long now=System.currentTimeMillis();SourceConfiguration config=services.database.configuration(source);StoredChannel channel=services.database.enabledChannel(source,key);if(channel==null)throw new DvrException(DvrException.Kind.SOURCE_UNAVAILABLE);DvrService.Prepared prepared=jobs.prepare(config,key,title==null?channel.displayChannel().name:title,programmeEnd>0?programmeStart:now,programmeEnd>0?programmeEnd:now+minutes*60000L,now);DvrJob job=prepared.job;ownedId=prepared.created?job.id:null;if(!active||epoch!=lifetime){if(prepared.created)jobs.cancel(job.id,System.currentTimeMillis());return;}handler.post(()->{if(!active||epoch!=lifetime)return;busy=false;ownedRunning=true;selectedId=job.id;offset=0;if(!prepared.created){ownedRunning=false;services.dvrScheduler.refresh();reload();update();return;}if(job.dueMs>job.createdMs){submittedId=job.id;ownedRunning=false;services.dvrScheduler.refresh();DvrUi.toast(this,R.string.dvr_plan_saved);}else if(DvrPlatform.start(this,job.id))submittedId=job.id;else{ownedRunning=false;io.execute(()->jobs.restrict(job.id,System.currentTimeMillis()));DvrUi.toast(this,R.string.dvr_start_restricted);}reload();update();});}catch(Exception error){int message=error instanceof DvrException&&((DvrException)error).kind==DvrException.Kind.CONFLICT?R.string.dvr_conflict:R.string.load_failed;handler.post(()->{if(active&&epoch==lifetime){busy=false;DvrUi.toast(this,message);update();}});}});}
    private void mutate(boolean remove){DvrJob row=selected();if(!active||loadFailed||row==null||busy)return;long dialogEpoch=beginDialog();dialog=new AlertDialog.Builder(this).setTitle(remove?R.string.dvr_delete:R.string.dvr_cancel).setMessage(getString(remove?R.string.dvr_delete_confirm:R.string.dvr_cancel_confirm,row.title)).setPositiveButton(android.R.string.ok,(d,w)->{if(!currentDialog(d,dialogEpoch))return;busy=true;update();long lifetime=epoch;io.execute(()->{int error=0;try{if(remove)services.recordings.delete(row.id);else{jobs.cancel(row.id,System.currentTimeMillis());services.dvrRecorder.stop(row.id);}services.dvrScheduler.refresh();}catch(app.lunatv.player.recording.DvrFiles.Busy locked){error=R.string.dvr_busy;}catch(Exception failure){error=R.string.load_failed;}int message=error;handler.post(()->{if(!active||epoch!=lifetime)return;busy=false;if(message!=0)DvrUi.toast(this,message);reload();update();});});}).setNegativeButton(android.R.string.cancel,null).create();dialog.show();}
    private void play(){if(!active||busy||loadFailed)return;DvrJob row=selected();if(row==null||row.state!=DvrJob.State.COMPLETED)return;stopScreen();startActivity(DvrPlayerActivity.intent(this,row.id));}
    private final Runnable tick=new Runnable(){public void run(){if(active){load();handler.postDelayed(this,1000);}}};
    protected void onStart(){
        super.onStart();services.dvrScheduler.refresh();active=true;epoch++;
        // A saved request can outlive its callback; trust the actual permission, not the saved flag.
        if(requestingNotifications&&DvrPlatform.notifications(this))requestingNotifications=false;
        if(requestingExact){requestingExact=false;if(!app.lunatv.player.recording.DvrAlarmScheduler.exact(this)){epgHandled=true;DvrUi.toast(this,R.string.dvr_exact_needed);}}
        handler.post(tick);
        if(!requestingNotifications){
            if(notificationAction!=NO_NOTIFICATION_ACTION)handler.post(this::continueAfterNotifications);
            else if(getIntent().getBooleanExtra("epg",false)&&!epgHandled)handler.post(this::offerProgramme);
        }
    }
    @Override public void finish(){stopScreen();super.finish();}
    protected void onStop(){stopScreen();super.onStop();}
    private void stopScreen(){if(!active)return;active=false;epoch++;request++;loading=false;busy=false;handler.removeCallbacks(tick);if(dialog!=null)dialog.dismiss();if(settingsUi!=null)settingsUi.close();settings.close();String id=ownedId;if(id!=null&&!id.equals(submittedId)){services.dvrRecorder.stop(id);io.execute(()->{jobs.cancel(id,System.currentTimeMillis());services.dvrScheduler.refresh();});}update();}
    protected void onDestroy(){io.shutdown();super.onDestroy();}
    protected void onSaveInstanceState(Bundle state){state.putInt("offset",offset);state.putString("selected",selectedId);state.putBoolean("epg_handled",epgHandled);state.putBoolean("exact_pending",requestingExact);state.putBoolean("notifications_pending",requestingNotifications);state.putInt("notification_action",notificationAction);super.onSaveInstanceState(state);}
    private void leave(){finish();}
    public void onBackPressed(){if(settings.isOpen())settings.back();else leave();}
    public boolean dispatchKeyEvent(KeyEvent event){if(settings!=null&&settings.isOpen()){int key=event.getKeyCode();if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){if(event.getAction()==KeyEvent.ACTION_DOWN)settings.move(key==KeyEvent.KEYCODE_DPAD_UP?-1:1);return true;}if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT||DrawerKeyPolicy.blocksPlayerShortcut(key))return true;}return super.dispatchKeyEvent(event);}
}
