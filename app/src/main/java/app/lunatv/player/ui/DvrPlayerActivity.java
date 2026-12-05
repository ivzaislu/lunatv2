package app.lunatv.player.ui;
import android.app.Activity;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.playback.*;
import app.lunatv.player.recording.DvrLibrary;
import java.util.concurrent.*;
@UnstableApi
public final class DvrPlayerActivity extends Activity {
    private final Handler handler=new Handler(Looper.getMainLooper());private final ExecutorService io=Executors.newSingleThreadExecutor();
    private AppServices services;private DvrLibrary library;private DvrService jobs;private PlaybackSettings settings;private PlaybackController controller;private DisplayRefreshController refresh;private DvrLibrary.Open opened;private Future<?> loading;
    private String id;private boolean preparing,prepared,loadFailed;private boolean active,autoplay=true,restored,completed,dragging;private long ticket,position,duration,lastSave;private SeekBar timeline;private TextView title,status,time;private Button pause;
    private final FinitePlayerRemote mediaKeys=new FinitePlayerRemote(new FinitePlayerRemote.Actions(){
        public void toggle(){togglePause();}public void play(){setPaused(false);}public void pause(){setPaused(true);}
        public void seekBy(long offset){if(prepared&&controller.seekable()){completed=false;controller.seekTo(controller.positionMs()+offset);}}
    });
    public static Intent intent(Context context,String id){return new Intent(context,DvrPlayerActivity.class).putExtra("job",id);}
    protected void attachBaseContext(Context base){super.attachBaseContext(DvrUi.localized(base));}
    protected void onCreate(Bundle state){super.onCreate(state);id=getIntent().getStringExtra("job");if(id==null){finish();return;}services=AppServices.get(this);library=services.recordings;jobs=services.dvr;settings=new PlaybackSettings(getSharedPreferences("playback",0),null);
        if(state!=null){position=state.getLong("position");duration=state.getLong("duration");completed=state.getBoolean("completed");autoplay=state.getBoolean("autoplay",true);restored=state.getBoolean("position_chosen",true);}
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);getWindow().getDecorView().setSystemUiVisibility(5894);
        LinearLayout root=DvrUi.root(this);PlayerView video=new PlayerView(this);root.addView(video,new LinearLayout.LayoutParams(-1,0,1));
        switch(settings.pictureMode()){case FIT_WIDTH:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH);break;case FIT_HEIGHT:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT);break;case ZOOM:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);break;case STRETCH:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FILL);break;default:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);}
        title=DvrUi.label(this,root);status=DvrUi.label(this,root);time=DvrUi.label(this,root);timeline=new SeekBar(this);timeline.setMax(10000);root.addView(timeline);
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar s){dragging=true;}public void onStopTrackingTouch(SeekBar s){dragging=false;seek(s.getProgress());}public void onProgressChanged(SeekBar s,int progress,boolean user){if(user&&!dragging)seek(progress);}});
        LinearLayout actions=new LinearLayout(this);root.addView(actions);pause=DvrUi.button(this,actions,R.string.vod_pause,this::togglePause);DvrUi.button(this,actions,R.string.vod_restart,this::restart);DvrUi.button(this,actions,R.string.dvr_back,this::finish);setContentView(root);pause.requestFocus();
        refresh=new DisplayRefreshController(this);controller=new PlaybackController(this,video,settings,(stateNow,attempt)->{if(!active||!prepared)return;status.setText(stateNow==PlaybackController.State.LOCKED?R.string.pc_locked:stateNow==PlaybackController.State.ERROR?R.string.dvr_file_unavailable:stateNow==PlaybackController.State.ENDED?R.string.vod_completed:stateNow==PlaybackController.State.PAUSED?R.string.player_paused:stateNow==PlaybackController.State.PLAYING?R.string.dvr_playing:R.string.player_buffering);pause.setText(stateNow==PlaybackController.State.LOCKED?R.string.vod_play:stateNow==PlaybackController.State.ERROR?R.string.vod_retry:stateNow==PlaybackController.State.PAUSED||stateNow==PlaybackController.State.ENDED?R.string.vod_play:R.string.vod_pause);if(stateNow==PlaybackController.State.PLAYING)completed=false;if(stateNow==PlaybackController.State.ENDED){completed=true;save();refresh.idle();}if(stateNow==PlaybackController.State.ERROR||stateNow==PlaybackController.State.LOCKED)refresh.idle();});
    }
    private void restart(){if(!active||controller==null)return;position=0;completed=false;restored=true;autoplay=true;if(prepared)controller.restart();else if(!preparing)loadRecording();else pendingLabel();}
    private void pendingLabel(){if(!prepared)pause.setText(loadFailed?R.string.vod_retry:autoplay?R.string.vod_pause:R.string.vod_play);}
    private void togglePause(){if(!active||controller==null)return;if(!prepared){if(loadFailed){autoplay=true;loadRecording();}else{autoplay=!autoplay;pendingLabel();}return;}if(controller.state()==PlaybackController.State.LOCKED){setPaused(false);return;}setPaused(controller.wantsPlayback());}
    private void setPaused(boolean paused){if(!active||controller==null)return;autoplay=!paused;if(!prepared){if(!paused&&loadFailed)loadRecording();else pendingLabel();return;}if(!paused&&completed){restart();return;}controller.setPaused(paused);}
    private void seek(int fraction){if(active&&prepared&&controller!=null&&controller.seekable()){completed=false;controller.seekTo(controller.durationMs()*fraction/10000);}}
    private String time(long millis){if(millis<0)return "--:--";long seconds=millis/1000;return String.format(getResources().getConfiguration().getLocales().get(0),"%d:%02d",seconds/60,seconds%60);}
    private void capture(){if(!prepared||opened==null||controller==null)return;position=Math.max(0,controller.positionMs());long known=controller.durationMs();if(known>0){duration=known;position=Math.min(position,duration);}}
    private void save(){capture();if(!prepared||opened==null)return;long d=duration,p=d>0?Math.min(position,d):position;boolean ended=completed;FiniteProgressWrites.enqueue(io,()->jobs.savePlayback(id,p,d,ended),"dvr",id);}
    private final Runnable tick=new Runnable(){public void run(){if(!active||!prepared||controller==null||opened==null)return;capture();long known=controller.durationMs();time.setText(time(position)+" / "+time(known)+(controller.seekable()?"":" · "+getString(R.string.dvr_no_timeline)));timeline.setEnabled(controller.seekable());if(!dragging&&known>0)timeline.setProgress((int)Math.min(10000,position*10000/known));if(controller.state()==PlaybackController.State.PLAYING)refresh.sample(controller.snapshot().frameRate);if(SystemClock.elapsedRealtime()-lastSave>=5000){save();lastSave=SystemClock.elapsedRealtime();}handler.postDelayed(this,1000);}};
    protected void onStart(){super.onStart();if(controller==null)return;active=true;loadRecording();}
    private void loadRecording(){if(!active||preparing)return;preparing=true;prepared=false;loadFailed=false;handler.removeCallbacks(tick);timeline.setEnabled(false);status.setText(R.string.loading);pendingLabel();long request=++ticket;loading=io.submit(()->{try{DvrLibrary.Open ready=library.open(id);handler.post(()->{if(!active||ticket!=request){ready.close();return;}loading=null;preparing=false;prepared=true;loadFailed=false;opened=ready;title.setText(ready.job.title);if(!restored){position=ready.progress.positionMs;duration=ready.progress.durationMs;completed=false;restored=true;}controller.playRecording(ready.playback,ready.job.title,position,autoplay&&!completed,ParentalPolicy.Target.channel(ready.job.sourceId,ready.job.channelKey));refresh.setActive(settings.afrEnabled());handler.post(tick);});}catch(Exception failure){handler.post(()->{if(active&&ticket==request){loading=null;preparing=false;prepared=false;loadFailed=true;status.setText(R.string.dvr_file_unavailable);pendingLabel();pause.requestFocus();}});}});}
    @Override public void finish(){stopPlayback();super.finish();}
    protected void onStop(){stopPlayback();super.onStop();}
    private void stopPlayback(){if(!active)return;active=false;mediaKeys.clear();if(controller!=null){if(prepared&&opened!=null)autoplay=controller.wantsPlayback();save();controller.suspend();refresh.setActive(false);}prepared=false;preparing=false;loadFailed=false;ticket++;if(loading!=null)loading.cancel(true);handler.removeCallbacks(tick);if(opened!=null)opened.close();opened=null;}
    protected void onSaveInstanceState(Bundle state){capture();state.putLong("position",position);state.putLong("duration",duration);state.putBoolean("completed",completed);state.putBoolean("autoplay",prepared&&controller!=null&&opened!=null?controller.wantsPlayback():autoplay);state.putBoolean("position_chosen",restored);super.onSaveInstanceState(state);}
    protected void onDestroy(){if(controller!=null)controller.release();io.shutdown();super.onDestroy();}
    @Override public boolean dispatchKeyEvent(KeyEvent event){if(mediaKeys.dispatch(event,active&&controller!=null))return true;return super.dispatchKeyEvent(event);}
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(!focused)mediaKeys.clear();}
}
