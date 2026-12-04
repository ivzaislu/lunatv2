package app.lunatv.player.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.AspectRatioFrameLayout;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import app.lunatv.player.playback.*;
import java.util.Locale;
import java.util.concurrent.*;

/** Finite playback. Intents contain catalog identities, never provider credentials or URLs. */
public final class VodPlayerActivity extends Activity {
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private PlaybackController controller;
    private DisplayRefreshController refresh;
    private VodService service;
    private PlaybackSettings settings;
    private StoredMedia item,next;
    private SourceConfiguration playbackConnection;
    private Future<?> loading,nextLoading;
    private final ExecutorService nextIo=Executors.newSingleThreadExecutor();
    private VodService.NextEpisodeLookup nextLookup;
    private boolean nextBusy;
    private String source,parent,id;
    private MediaEntry.Kind kind;
    private boolean active,autoplay=true,dragging;
    private long ticket,savedPosition,savedDuration;
    private boolean completed,archive,archiveLoaded;
    private long archiveStart,archiveEnd;
    private String archiveKey;
    private CatchupService catchup;
    private TextView title,status,time;
    private SeekBar timeline;
    private Button pause,nextButton;
    public static Intent intent(Context context,StoredMedia row){
        return new Intent(context,VodPlayerActivity.class).putExtra("source",row.sourceId)
            .putExtra("kind",row.entry.kind.name()).putExtra("parent",row.entry.seriesId).putExtra("id",row.entry.id);
    }
    public static Intent archiveIntent(Context context,String source,String key,EpgProgramme programme){
        return new Intent(context,VodPlayerActivity.class).putExtra("archive",true).putExtra("source",source).putExtra("kind","MOVIE")
            .putExtra("channel_key",key).putExtra("start",programme.startMillis).putExtra("end",programme.endMillis).putExtra("title",programme.title);
    }
    @Override protected void attachBaseContext(Context base){
        Locale locale=new AppearanceSettings(base.getSharedPreferences("appearance",MODE_PRIVATE)).language().locale();
        if(locale==null){super.attachBaseContext(base);return;}
        Configuration c=new Configuration(base.getResources().getConfiguration());c.setLocale(locale);c.setLayoutDirection(locale);
        super.attachBaseContext(base.createConfigurationContext(c));
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        archive=getIntent().getBooleanExtra("archive",false);archiveStart=getIntent().getLongExtra("start",0);archiveEnd=getIntent().getLongExtra("end",0);archiveKey=getIntent().getStringExtra("channel_key");
        source=getIntent().getStringExtra("source");parent=getIntent().getStringExtra("parent");id=getIntent().getStringExtra("id");
        try{kind=MediaEntry.Kind.valueOf(getIntent().getStringExtra("kind"));}catch(RuntimeException ex){finish();return;}
        if(state!=null){savedPosition=state.getLong("position");savedDuration=state.getLong("duration");completed=state.getBoolean("completed");autoplay=state.getBoolean("autoplay",true);}
        service=AppServices.get(this).vod;catchup=AppServices.get(this).catchup;
        settings=new PlaybackSettings(getSharedPreferences("playback",MODE_PRIVATE),null);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(getColor(R.color.background));
        PlayerView video=new PlayerView(this);root.addView(video,new LinearLayout.LayoutParams(-1,0,1));
        switch(settings.pictureMode()){
            case FIT_WIDTH:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH);break;
            case FIT_HEIGHT:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT);break;
            case ZOOM:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);break;
            case STRETCH:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FILL);break;
            default:video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }
        title=label(root);status=label(root);time=label(root);
        timeline=new SeekBar(this);timeline.setMax(10000);root.addView(timeline);
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onStopTrackingTouch(SeekBar s){dragging=false;seek(s.getProgress());}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user&&!dragging)seek(progress);}
        });
        LinearLayout actions=new LinearLayout(this);root.addView(actions);
        pause=button(actions,R.string.vod_pause,()->{if(controller!=null)controller.togglePause();});
        button(actions,R.string.vod_restart,()->{if(controller!=null){completed=false;controller.seekTo(0);controller.setPaused(false);}});
        nextButton=button(actions,R.string.vod_next_episode,this::nextEpisode);nextButton.setEnabled(false);if(archive)nextButton.setVisibility(View.GONE);
        if(archive)button(actions,R.string.live_tv,()->{setResult(RESULT_OK,new Intent().putExtra("archive_live",true).putExtra("source",source).putExtra("channel_key",archiveKey));finish();});
        button(actions,R.string.player_guide,this::finish);
        setContentView(root);pause.requestFocus();
        refresh=new DisplayRefreshController(this);
        controller=new PlaybackController(this,video,settings,(s,a)->{
            if(!active)return;
            status.setText(s==PlaybackController.State.LOCKED?R.string.pc_locked:s==PlaybackController.State.ERROR?R.string.load_failed:s==PlaybackController.State.ENDED?R.string.vod_completed:R.string.vod_playing);
            pause.setText(s==PlaybackController.State.LOCKED?R.string.vod_play:s==PlaybackController.State.ERROR?R.string.vod_retry:controller!=null&&controller.wantsPlayback()?R.string.vod_pause:R.string.vod_play);
            if(s==PlaybackController.State.PLAYING)completed=false;
            if(s==PlaybackController.State.ENDED){completed=true;save();refresh.idle();}
            if(s==PlaybackController.State.ERROR||s==PlaybackController.State.LOCKED)refresh.idle();
        });
    }
    private TextView label(LinearLayout root){TextView v=new TextView(this);v.setTextColor(getColor(R.color.text_primary));v.setTextSize(18);root.addView(v);return v;}
    private Button button(LinearLayout bar,int text,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setOnClickListener(v->action.run());bar.addView(b,new LinearLayout.LayoutParams(0,-2,1));return b;}
    private void seek(int fraction){if(controller!=null){controller.seekTo((long)(controller.durationMs()*(fraction/10000.0)));completed=false;}}
    @Override protected void onStart(){
        super.onStart();if(controller==null)return;active=true;long request=++ticket;
        if(archive){loadArchive(request);return;}
        loading=io.submit(()->{
            try{
                SourceConfiguration connection=service.connection(source);
                StoredMedia ready=service.playable(source,kind,parent,id);
                StoredMedia following=service.nextEpisode(ready);
                ParentalPolicy.Target parentalTarget=service.parentalTarget(ready);
                handler.post(()->{
                    if(!active||request!=ticket)return;
                    boolean first=item==null;item=ready;playbackConnection=connection;next=following;nextButton.setText(R.string.vod_next_episode);nextButton.setEnabled(next!=null||(ready.entry.kind==MediaEntry.Kind.EPISODE&&connection.source.type==IptvSource.Type.VPORTAL));title.setText(item.entry.name);
                    if(first&&savedDuration==0&&savedPosition==0&&!completed){savedPosition=ready.completed?0:ready.positionMs;savedDuration=ready.durationMs;}
                    controller.playVod(new Channel(item.entry.name,item.entry.url,"","",item.entry.poster),savedPosition,()->service.resolve(source,kind,parent,id,settings.vodQuality()),parentalTarget);
                    controller.setPaused(!autoplay||completed);refresh.setActive(settings.afrEnabled());handler.post(tick);
                });
            }catch(Exception ex){handler.post(()->{if(active&&request==ticket)status.setText(R.string.load_failed);});}
        });
    }
    private void loadArchive(long request){
        loading=io.submit(()->{
            try{
                SourceConfiguration connection=service.connection(source);
                CatchupPolicy.Result plan=catchup.prepare(connection,archiveKey,archiveStart,archiveEnd,System.currentTimeMillis());
                if(plan.availability!=CatchupPolicy.Availability.AVAILABLE)throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
                long position=catchup.position(source,archiveKey,archiveStart,archiveEnd);
                handler.post(()->{
                    if(!active||request!=ticket)return;
                    if(!archiveLoaded&&savedPosition==0)savedPosition=position;archiveLoaded=true;playbackConnection=connection;savedDuration=plan.durationMs;
                    title.setText(getIntent().getStringExtra("title"));
                    controller.playArchive(plan.stream,savedPosition,plan.durationMs,()->{
                        CatchupPolicy.Result ready=catchup.resolve(connection,archiveKey,archiveStart,archiveEnd,System.currentTimeMillis());
                        if(ready.availability!=CatchupPolicy.Availability.AVAILABLE)throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);return ready.stream;
                    },ParentalPolicy.Target.channel(source,archiveKey));
                    controller.setPaused(!autoplay);refresh.setActive(settings.afrEnabled());handler.post(tick);
                });
            }catch(SourceException|RuntimeException ex){handler.post(()->{if(active&&request==ticket)status.setText(R.string.archive_unavailable);});}
        });
    }
    private void nextEpisode(){
        if(!active||nextBusy)return;
        if(next!=null){startActivity(intent(this,next));finish();return;}
        if(item==null||playbackConnection==null||playbackConnection.source.type!=IptvSource.Type.VPORTAL)return;
        StoredMedia row=item;SourceConfiguration connection=playbackConnection;long request=ticket;
        VodService.NextEpisodeLookup existing=nextLookup;nextBusy=true;nextButton.setEnabled(false);nextButton.setText(R.string.loading);
        nextLoading=nextIo.submit(()->{
            try{
                VodService.NextEpisodeLookup lookup=existing==null?service.openNextEpisodeLookup(connection,row):existing;
                VodService.NextEpisodeResult result=lookup.advance();
                handler.post(()->{
                    if(!active||request!=ticket)return;
                    nextBusy=false;nextLoading=null;nextLookup=lookup;next=result.next;
                    nextButton.setEnabled(next!=null||!result.complete);
                    nextButton.setText(next!=null?R.string.vod_next_episode:result.complete?R.string.vod_no_next:R.string.vod_next_more);
                });
            }catch(SourceException|RuntimeException ex){handler.post(()->{
                if(!active||request!=ticket)return;
                nextBusy=false;nextLoading=null;nextLookup=null;nextButton.setEnabled(true);nextButton.setText(R.string.vod_next_retry);
            });}
        });
    }
    private final Runnable tick=new Runnable(){public void run(){
        if(!active)return;
        long d=controller.durationMs(),p=controller.positionMs();
        timeline.setEnabled(controller.seekable());if(!dragging)timeline.setProgress(d>0?(int)(10000.0*p/d):0);
        time.setText(clock(p)+" / "+clock(d));refresh.sample(controller.snapshot().frameRate);save();handler.postDelayed(this,5000);
    }};
    private static String clock(long ms){long s=Math.max(0,ms)/1000;return String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60);}
    private void capture(){if(controller!=null){savedPosition=controller.positionMs();long duration=controller.durationMs();if(duration>0)savedDuration=duration;}}
    private void save(){
        if(archive){
            if(!archiveLoaded||playbackConnection==null)return;capture();
            long position=Math.min(savedPosition,archiveEnd-archiveStart),request=ticket;SourceConfiguration connection=playbackConnection;
            io.submit(()->{try{catchup.saveProgress(connection,archiveKey,archiveStart,archiveEnd,position,System.currentTimeMillis());}catch(SourceException|RuntimeException ex){handler.post(()->{if(active&&request==ticket)status.setText(R.string.vod_save_failed);});}});return;
        }
        if(item==null||playbackConnection==null||controller.durationMs()<=0)return;capture();if(savedDuration<=0)return;
        StoredMedia row=item;long p=Math.min(savedPosition,savedDuration),d=savedDuration,at=System.currentTimeMillis();boolean done=completed;SourceConfiguration connection=playbackConnection;long request=ticket;
        io.submit(()->{try{service.saveProgressVerified(connection,row,p,d,done,at);}catch(SourceException ex){handler.post(()->{if(active&&request==ticket)status.setText(R.string.vod_save_failed);});}});
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        int key=event.getKeyCode();
        boolean media=key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD||key==KeyEvent.KEYCODE_MEDIA_REWIND;
        if(media&&active&&controller!=null){
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)controller.togglePause();
                else if(key==KeyEvent.KEYCODE_MEDIA_PLAY)controller.setPaused(false);
                else if(key==KeyEvent.KEYCODE_MEDIA_PAUSE)controller.setPaused(true);
                else if(controller.seekable()){completed=false;controller.seekTo(controller.positionMs()+(key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD?30000:-30000));}
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    @Override protected void onSaveInstanceState(Bundle out){capture();out.putLong("position",savedPosition);out.putLong("duration",savedDuration);out.putBoolean("completed",completed);out.putBoolean("autoplay",controller!=null&&controller.wantsPlayback());super.onSaveInstanceState(out);}
    @Override protected void onStop(){
        if(controller!=null){autoplay=controller.wantsPlayback();save();controller.suspend();refresh.setActive(false);}
        active=false;ticket++;if(nextLoading!=null){nextLoading.cancel(true);nextLoading=null;}nextBusy=false;nextLookup=null;if(loading!=null){loading.cancel(true);loading=null;}handler.removeCallbacks(tick);super.onStop();
    }
    @Override protected void onDestroy(){if(controller!=null)controller.release();io.shutdown();nextIo.shutdownNow();super.onDestroy();}
}
