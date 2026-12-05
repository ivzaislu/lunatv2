package app.lunatv.player.ui;
import android.app.*;
import android.content.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.*;
import app.lunatv.player.R;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import app.lunatv.player.playback.*;
import java.util.*;
import java.util.concurrent.*;
@UnstableApi
public final class MultiviewActivity extends Activity {
    private final MultiviewSession session=new MultiviewSession();private final PlaybackController[] players=new PlaybackController[2];
    private final FrameLayout[] panes=new FrameLayout[2];private final PlayerView[] videos=new PlayerView[2];private final TextView[] labels=new TextView[2];
    private final String[] names=new String[2];private final PlaybackController.State[] states={PlaybackController.State.IDLE,PlaybackController.State.IDLE};
    private final Handler main=new Handler(Looper.getMainLooper());private final ExecutorService io=Executors.newSingleThreadExecutor();
    private AppServices services;private MultiviewService catalogue;private PlaybackSettings playback;private SettingsPanel settings;private MultiviewSettingsPanel settingsUi;private AlertDialog dialog;private Future<?> loading;
    private final boolean[] autoplay={true,true};
    private final MultiviewService.Binding[] bindings=new MultiviewService.Binding[2];
    private Future<?> validation;private boolean validating;
    private Button removeButton,retryButton,fullButton;
    private boolean active;private long epoch,request;
    private final MultiviewChooserState chooserState=new MultiviewChooserState();
    public static Intent intent(Context context,StoredChannel channel){Intent intent=new Intent(context,MultiviewActivity.class);if(channel!=null)intent.putExtra("source",channel.sourceId).putExtra("key",channel.key);return intent;}
    protected void attachBaseContext(Context base){super.attachBaseContext(DvrUi.localized(base));}
    protected void onCreate(Bundle saved){super.onCreate(saved);services=AppServices.get(this);catalogue=services.multiview;playback=new PlaybackSettings(getSharedPreferences("playback",0),null);
        LinearLayout root=(LinearLayout)getLayoutInflater().inflate(R.layout.activity_multiview,null);FrameLayout host=new FrameLayout(this);host.addView(root);settings=new SettingsPanel(this,host,root,()->{});setContentView(host);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int[] paneIds={R.id.mv_pane_0,R.id.mv_pane_1},videoIds={R.id.mv_video_0,R.id.mv_video_1},labelIds={R.id.mv_status_0,R.id.mv_status_1};
        for(int i=0;i<2;i++){int slot=i;panes[i]=findViewById(paneIds[i]);videos[i]=findViewById(videoIds[i]);labels[i]=findViewById(labelIds[i]);panes[i].setPadding(3,3,3,3);panes[i].setContentDescription(getString(R.string.mv_window,i+1));panes[i].setOnFocusChangeListener((v,focus)->{if(focus)select(slot);});panes[i].setOnClickListener(v->choose(slot,0));
            switch(playback.pictureMode()){case FIT_WIDTH:videos[i].setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH);break;case FIT_HEIGHT:videos[i].setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT);break;case ZOOM:videos[i].setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);break;case STRETCH:videos[i].setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FILL);break;default:videos[i].setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);}
            String source=saved==null?(i==0?getIntent().getStringExtra("source"):null):saved.getString("source"+i),key=saved==null?(i==0?getIntent().getStringExtra("key"):null):saved.getString("key"+i);
            if(source!=null&&key!=null)try{session.put(i,new MultiviewSession.Ref(source,key));autoplay[i]=saved==null||saved.getBoolean("play"+i,true);}catch(IllegalArgumentException ignored){}
        }
        if(saved!=null){
            session.select(Math.max(0,Math.min(1,saved.getInt("selected"))));
            chooserState.restore(saved.getInt("chooser_slot",-1),saved.getInt("chooser_offset",-1));
        }
        LinearLayout actions=findViewById(R.id.mv_actions);DvrUi.button(this,actions,R.string.mv_choose,()->choose(session.selected(),0));removeButton=DvrUi.button(this,actions,R.string.mv_remove,this::remove);retryButton=DvrUi.button(this,actions,R.string.mv_retry,this::retry);fullButton=DvrUi.button(this,actions,R.string.mv_full,this::full);DvrUi.button(this,actions,R.string.player_settings,this::openSettings);DvrUi.button(this,actions,R.string.dvr_back,this::leave);
        panes[session.selected()].requestFocus();render();
    }
    private void openSettings(){if(!active)return;if(settingsUi!=null)settingsUi.close();settingsUi=new MultiviewSettingsPanel(this,settings,services.multiviewSettings,()->{stopPlayback();if(active)startPlayback();},null);settingsUi.open();}
    private void select(int slot){if(!active)return;session.select(slot);for(int i=0;i<2;i++)if(i!=slot&&players[i]!=null)players[i].setAudioActive(false);if(players[slot]!=null)players[slot].setAudioActive(session.audio(slot));render();}
    private void render(){boolean filled=session.ref(session.selected())!=null;if(removeButton!=null){removeButton.setEnabled(active&&filled);retryButton.setEnabled(active&&filled&&services.multiviewSettings.enabled());fullButton.setEnabled(active&&filled);}for(int i=0;i<2;i++){GradientDrawable border=new GradientDrawable();border.setColor(getColor(R.color.card));border.setStroke(3,getColor(i==session.selected()?R.color.accent:R.color.card));panes[i].setBackground(border);String state=!services.multiviewSettings.enabled()?getString(R.string.mv_enable_needed):session.ref(i)==null?getString(R.string.mv_empty):states[i]==PlaybackController.State.LOCKED?getString(R.string.pc_locked):states[i]==PlaybackController.State.ERROR?getString(R.string.mv_error):getString(states[i]==PlaybackController.State.PLAYING?R.string.player_live:states[i]==PlaybackController.State.PAUSED?R.string.player_paused:R.string.mv_loading);labels[i].setText((names[i]==null?getString(R.string.mv_window,i+1):names[i])+"\n"+state+(players[i]!=null&&session.audio(i)?" · "+getString(R.string.mv_audio):""));}}
    private void startPane(int slot){if(!active)return;bindings[slot]=null;if(players[slot]!=null){players[slot].release();players[slot]=null;}states[slot]=PlaybackController.State.IDLE;if(!active||!services.multiviewSettings.enabled()||session.ref(slot)==null){render();return;}
        MultiviewSession.Ref ref=session.ref(slot);session.invalidate(slot);long version=session.version(slot);java.util.concurrent.atomic.AtomicReference<MultiviewService.Binding> resolved=new java.util.concurrent.atomic.AtomicReference<>();
        PlaybackController controller=new PlaybackController(this,videos[slot],playback,(state,attempt)->{if(session.accepts(slot,version)){states[slot]=state;if(state==PlaybackController.State.CONNECTING||state==PlaybackController.State.RETRYING||state==PlaybackController.State.ERROR)bindings[slot]=null;render();}},services.multiviewSettings.quality());players[slot]=controller;controller.setAudioActive(session.audio(slot));controller.setLiveStreamListener(channel->{MultiviewService.Binding binding=resolved.get();if(session.accepts(slot,version)&&binding!=null&&binding.stream==channel){bindings[slot]=binding;names[slot]=channel.name;render();}});
        controller.play(new Channel("","","","",""),autoplay[slot],ref.source+":"+ref.key,()->{MultiviewService.Binding ready=catalogue.resolveBound(ref);resolved.set(ready);return ready.stream;},app.lunatv.player.data.ParentalPolicy.Target.channel(ref.source,ref.key));render();
    }
    private void startPlayback(){session.start();if(!services.multiviewSettings.enabled()){DvrUi.toast(this,R.string.mv_enable_needed);render();return;}for(int i=0;i<2;i++)startPane(i);select(session.selected());}
    private void stopPlayback(){session.stop();Arrays.fill(bindings,null);for(int i=0;i<2;i++)if(players[i]!=null){if(players[i].state()!=PlaybackController.State.ERROR)autoplay[i]=players[i].wantsPlayback();players[i].release();players[i]=null;states[i]=PlaybackController.State.PAUSED;}}
    private void retry(){if(!active)return;autoplay[session.selected()]=true;startPane(session.selected());}
    private void remove(){if(!active)return;int slot=session.selected();session.put(slot,null);names[slot]=null;startPane(slot);select(slot);}
    private void choose(int slot,int offset){if(!active)return;if(!services.multiviewSettings.enabled()){DvrUi.toast(this,R.string.mv_enable_needed);return;}
        MultiviewChooserState.Request pending=chooserState.begin(slot,offset);if(pending==null)return;
        if(dialog!=null)dialog.dismiss();if(loading!=null)loading.cancel(true);long ticket=++request,lifetime=epoch;
        loading=io.submit(()->{try{List<StoredChannel> rows=catalogue.page(offset);List<String> choices=new ArrayList<>();for(StoredChannel row:rows)choices.add(row.displayChannel().name+" · "+row.displayChannel().group);int count=rows.size();if(offset>0)choices.add(getString(R.string.player_previous));if(count==100)choices.add(getString(R.string.player_next));if(choices.isEmpty())choices.add(getString(R.string.mv_empty_catalogue));
            main.post(()->{if(!active||epoch!=lifetime||ticket!=request||!chooserState.complete(pending))return;loading=null;dialog=new AlertDialog.Builder(this).setTitle(R.string.mv_choose).setItems(choices.toArray(new String[0]),(d,index)->{if(!active||epoch!=lifetime||ticket!=request||dialog!=d||!dialog.isShowing())return;if(index<count){StoredChannel row=rows.get(index);if(!session.put(slot,new MultiviewSession.Ref(row.sourceId,row.key))){DvrUi.toast(this,R.string.mv_duplicate);return;}names[slot]=row.displayChannel().name;autoplay[slot]=true;startPane(slot);panes[slot].requestFocus();select(slot);}else if(offset>0&&index==count)choose(slot,Math.max(0,offset-100));else if(count==100)choose(slot,offset+100);}).setNegativeButton(android.R.string.cancel,null).create();dialog.show();});
        }catch(RuntimeException failure){main.post(()->{if(active&&epoch==lifetime&&ticket==request&&chooserState.complete(pending)){loading=null;DvrUi.toast(this,R.string.load_failed);}});}});
    }
    private final Runnable checkSources=new Runnable(){public void run(){
        if(!active)return;
        if(!validating&&(bindings[0]!=null||bindings[1]!=null)){
            validating=true;long lifetime=epoch;MultiviewService.Binding[] expected=bindings.clone();long[] versions={session.version(0),session.version(1)};
            validation=io.submit(()->{boolean[] valid={true,true};for(int i=0;i<2;i++)if(expected[i]!=null)try{valid[i]=catalogue.current(expected[i]);}catch(RuntimeException unavailable){valid[i]=false;}
                main.post(()->{if(!active||epoch!=lifetime)return;validating=false;for(int i=0;i<2;i++)if(!valid[i]&&bindings[i]==expected[i]&&session.accepts(i,versions[i])){
                    session.invalidate(i);bindings[i]=null;if(players[i]!=null){if(players[i].state()!=PlaybackController.State.ERROR)autoplay[i]=players[i].wantsPlayback();players[i].release();players[i]=null;}states[i]=PlaybackController.State.ERROR;
                }render();});
            });
        }
        main.postDelayed(this,5000);
    }};
    private void full(){if(!active)return;MultiviewSession.Ref ref=session.ref(session.selected());if(ref==null)return;setResult(RESULT_OK,new Intent().putExtra("multiview_live",true).putExtra("source",ref.source).putExtra("channel_key",ref.key));finish();}
    private void leave(){finish();}
    protected void onStart(){super.onStart();active=true;epoch++;startPlayback();main.post(checkSources);
        MultiviewChooserState.Request pending=chooserState.start();
        if(pending!=null&&services.multiviewSettings.enabled())choose(pending.slot,pending.offset);
    }
    @Override public void finish(){stopScreen();chooserState.discard();super.finish();}
    protected void onStop(){stopScreen();super.onStop();}
    private void stopScreen(){if(!active)return;active=false;chooserState.stop();epoch++;request++;validating=false;main.removeCallbacks(checkSources);if(validation!=null)validation.cancel(true);if(loading!=null)loading.cancel(true);if(dialog!=null)dialog.dismiss();if(settingsUi!=null)settingsUi.close();settings.close();stopPlayback();render();}
    protected void onDestroy(){io.shutdownNow();super.onDestroy();}
    protected void onSaveInstanceState(Bundle state){for(int i=0;i<2;i++){MultiviewSession.Ref ref=session.ref(i);if(ref!=null){state.putString("source"+i,ref.source);state.putString("key"+i,ref.key);state.putBoolean("play"+i,players[i]!=null&&players[i].state()!=PlaybackController.State.ERROR?players[i].wantsPlayback():autoplay[i]);}}state.putInt("selected",session.selected());
        MultiviewChooserState.Request pending=chooserState.saved();
        if(pending!=null){state.putInt("chooser_slot",pending.slot);state.putInt("chooser_offset",pending.offset);}
        else{state.remove("chooser_slot");state.remove("chooser_offset");}
        super.onSaveInstanceState(state);}
    public void onBackPressed(){if(settings.isOpen())settings.back();else leave();}
    public boolean dispatchKeyEvent(KeyEvent event){int key=event.getKeyCode();if(settings.isOpen()){if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){if(event.getAction()==KeyEvent.ACTION_DOWN)settings.move(key==KeyEvent.KEYCODE_DPAD_UP?-1:1);return true;}if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT||DrawerKeyPolicy.blocksPlayerShortcut(key))return true;}
        if((key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY)&&active){PlaybackController player=players[session.selected()];if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){int slot=session.selected();if(player==null){if(key==KeyEvent.KEYCODE_MEDIA_PAUSE)autoplay[slot]=false;else if(session.ref(slot)!=null&&services.multiviewSettings.enabled()){autoplay[slot]=true;startPane(slot);}}else{boolean paused=key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE&&player.state()!=PlaybackController.State.LOCKED&&player.wantsPlayback();autoplay[slot]=!paused;player.setPaused(paused);}}return true;}return super.dispatchKeyEvent(event);}
}
