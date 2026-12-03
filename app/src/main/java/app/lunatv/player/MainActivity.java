package app.lunatv.player;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import app.lunatv.player.playback.BufferProfile;
import app.lunatv.player.playback.PictureMode;
import app.lunatv.player.playback.DisplayRefreshController;
import app.lunatv.player.playback.PlaybackSettings;
import app.lunatv.player.playback.AudioOutputMode;
import app.lunatv.player.playback.TrackLanguage;
import app.lunatv.player.playback.OsdPreferences;
import app.lunatv.player.playback.SourceSelection;
import androidx.media3.ui.AspectRatioFrameLayout;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.media3.ui.PlayerView;
import app.lunatv.player.data.ChannelDb;
import app.lunatv.player.data.PlaylistClient;
import app.lunatv.player.model.Channel;
import app.lunatv.player.playback.PlaybackController;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import android.os.SystemClock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@UnstableApi
public final class MainActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Channel> all = new ArrayList<>();
    private final List<Channel> shown = new ArrayList<>();
    private final List<String> groups = new ArrayList<>();
    private ListView groupList, channelList;
    private LinearLayout groupPanel, channelPanel, root, toolbar, rightPanel;
    private EditText source;
    private TextView status, title;
    private PlayerView playerView;
    private PlaybackController playback;
    private ChannelDb database;
    private Channel selected;
    private Button load;
    private boolean full;
    private final Set<Integer> handledKeys=new HashSet<>();
    private long lastZapAt;
    private final Set<Integer> blockedRepeats=new HashSet<>();
    private FrameLayout videoFrame;
    private LinearLayout osd;
    private TextView osdTitle, osdState, videoMessage, osdGroup, osdClock, osdFormat;
    private LinearLayout osdActions;
    private final java.util.LinkedHashMap<Button,Integer> osdButtons=new java.util.LinkedHashMap<>();
    private final Runnable osdTick=new Runnable(){
        @Override public void run(){
            if(!started||!full||osd.getVisibility()!=View.VISIBLE)return;
            updateOsdInfo();uiHandler.postDelayed(this,1000);
        }
    };
    private Button pauseButton;
    private final Handler uiHandler=new Handler(Looper.getMainLooper());
    private final Runnable hideControls=()->hideOsd();
    private PlaybackSettings playbackSettings;
    private BufferProfile bufferProfile;
    private PictureMode pictureMode;
    private DisplayRefreshController refreshController;
    private boolean started;
    private boolean resumeAutoplay=true;
    private AlertDialog streamInfoDialog;
    private final Runnable diagnosticsTick=new Runnable(){
        @Override public void run(){
            if(!started||streamInfoDialog==null||!streamInfoDialog.isShowing()||playback==null)return;
            streamInfoDialog.setMessage(playbackInfoText());
            uiHandler.postDelayed(this,1000);
        }
    };
    private final Runnable refreshTick=new Runnable(){
        @Override public void run(){
            if(!started||!full||!playbackSettings.afrEnabled())return;
            if(playback!=null&&playback.state()==PlaybackController.State.PLAYING){
                refreshController.sample(playback.snapshot().frameRate);
            }
            uiHandler.postDelayed(this,1000);
        }
    };
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private int color(int res) { return getColor(res); }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        database = new ChannelDb(getApplicationContext());
        playbackSettings=new PlaybackSettings(getSharedPreferences("playback",MODE_PRIVATE),getPreferences(MODE_PRIVATE));
        bufferProfile=playbackSettings.bufferProfile();
        pictureMode=playbackSettings.pictureMode();
        refreshController=new DisplayRefreshController(this);
        makeUi();
        io.execute(() -> {
            try {
                List<Channel> channels = database.readAll();
                runOnUiThread(() -> { if (!isDestroyed()) showChannels(channels); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (!isDestroyed()) status.setText(R.string.load_failed); });
            }
        });
    }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    private TextView label(String value, int size, int tint) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(tint);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        return t;
    }
    private void makeUi() {
        root = column();
        root.setBackgroundColor(color(R.color.background));
        root.setPadding(dp(18), dp(14), dp(18), dp(14));
        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = label("LunaTV", 24, color(R.color.accent));
        toolbar.addView(brand);
        source = new EditText(this);
        source.setSingleLine(true);
        source.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        source.setHint(R.string.playlist_hint);
        source.setTextColor(color(R.color.text_primary));
        source.setHintTextColor(color(R.color.text_secondary));
        toolbar.addView(source, new LinearLayout.LayoutParams(0, dp(50), 1));
        load = new Button(this);
        load.setText(R.string.load_playlist);
        load.setOnClickListener(v -> loadPlaylist());
        toolbar.addView(load);
        Button settingsButton=new Button(this);
        settingsButton.setText(R.string.player_settings);
        settingsButton.setOnClickListener(v->choosePlaybackSettings());
        toolbar.addView(settingsButton);
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(60)));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        groupPanel = column();
        groupPanel.setBackgroundColor(color(R.color.panel));
        groupPanel.addView(label(getString(R.string.live_tv), 20, color(R.color.accent)));
        groupList = new ListView(this);
        groupList.setDivider(null);
        groupPanel.addView(groupList, new LinearLayout.LayoutParams(-1, 0, 1));
        channelPanel = column();
        channelPanel.setBackgroundColor(color(R.color.panel));
        channelList = new ListView(this);
        channelList.setDivider(null);
        channelPanel.addView(channelList, new LinearLayout.LayoutParams(-1, 0, 1));
        rightPanel = column();
        playerView = new PlayerView(this);
        playerView.setUseController(false);
        applyPictureMode();
        playerView.setFocusable(false);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);
        videoFrame=new FrameLayout(this);
        videoFrame.setFocusable(true);
        videoFrame.addView(playerView,new FrameLayout.LayoutParams(-1,-1));
        videoMessage=label("",18,color(R.color.text_primary));
        videoMessage.setGravity(Gravity.CENTER);
        videoMessage.setBackgroundColor(0xCC121619);
        FrameLayout.LayoutParams messageParams=new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER);
        videoFrame.addView(videoMessage,messageParams);
        videoMessage.setVisibility(View.GONE);
        makeOsd();
        rightPanel.addView(videoFrame, new LinearLayout.LayoutParams(-1, 0, 3));
        title = label(getString(R.string.empty_guide), 24, color(R.color.text_primary));
        rightPanel.addView(title);
        status = label("", 16, color(R.color.text_secondary));
        rightPanel.addView(status);
        content.addView(groupPanel, new LinearLayout.LayoutParams(0, -1, 2));
        LinearLayout.LayoutParams channels = new LinearLayout.LayoutParams(0, -1, 3);
        channels.setMargins(dp(6),0,dp(6),0);
        content.addView(channelPanel, channels);
        content.addView(rightPanel, new LinearLayout.LayoutParams(0, -1, 5));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        groupList.setOnItemClickListener((parent, view, pos, id) -> { showGroup(pos); channelList.requestFocus(); });
        channelList.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < 0 || pos >= shown.size()) return;
            Channel c = shown.get(pos);
            if (selected == c && playback != null) { setFull(true); return; }
            tune(c);
        });
        setContentView(root);
        source.requestFocus();
    }
    private void makeOsd(){
        osd=column();osd.setPadding(dp(24),dp(12),dp(24),dp(16));
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);
        osdTitle=label("",25,color(R.color.text_primary));osdTitle.setSingleLine(true);
        osdTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(osdTitle,new LinearLayout.LayoutParams(0,-2,1));
        osdClock=label("",18,color(R.color.text_primary));top.addView(osdClock);
        osd.addView(top);
        LinearLayout details=new LinearLayout(this);details.setGravity(Gravity.CENTER_VERTICAL);
        osdGroup=label("",16,color(R.color.text_secondary));osdGroup.setSingleLine(true);
        osdGroup.setEllipsize(android.text.TextUtils.TruncateAt.END);
        details.addView(osdGroup,new LinearLayout.LayoutParams(0,-2,1));
        osdFormat=label("",14,color(R.color.text_secondary));details.addView(osdFormat);
        osdState=label("",15,color(R.color.accent));details.addView(osdState);osd.addView(details);
        osdActions=new LinearLayout(this);osdActions.setGravity(Gravity.CENTER_VERTICAL);
        osd.addView(osdActions,new LinearLayout.LayoutParams(-1,dp(54)));
        action(R.string.player_previous,OsdPreferences.PREVIOUS,()->zap(-1));
        pauseButton=action(R.string.player_pause,0,()->{if(playback!=null)playback.togglePause();});
        action(R.string.player_next,OsdPreferences.NEXT,()->zap(1));
        action(R.string.player_audio,OsdPreferences.AUDIO,()->chooseTrack(C.TRACK_TYPE_AUDIO));
        action(R.string.player_subtitles,OsdPreferences.SUBTITLES,()->chooseTrack(C.TRACK_TYPE_TEXT));
        action(R.string.player_settings,0,()->choosePlaybackSettings());
        action(R.string.player_info,OsdPreferences.INFO,()->showPlaybackInfo());
        action(R.string.player_guide,0,()->setFull(false));
        videoFrame.addView(osd,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        applyOsdPreferences();osd.setVisibility(View.GONE);
    }
    private Button action(int label,int bit,Runnable click){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextSize(15);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(4),0,dp(4),0);
        b.setMaxLines(2);b.setTextColor(color(R.color.text_primary));b.setFocusable(true);
        StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused},buttonBackground(0xFF007D75,color(R.color.accent)));
        background.addState(new int[]{},buttonBackground(color(R.color.card),color(R.color.card)));
        b.setBackground(background);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);
        lp.setMargins(dp(3),0,dp(3),0);
        osdActions.addView(b,lp);osdButtons.put(b,bit);
        b.setOnClickListener(v->{scheduleOsdHide();click.run();});
        b.setOnFocusChangeListener((v,focused)->{if(focused)scheduleOsdHide();});
        return b;
    }
    private void applyOsdPreferences(){
        osd.setBackgroundColor((OsdPreferences.alpha(playbackSettings.osdOpacity())<<24)|0x20282D);
        int mask=playbackSettings.osdActions();
        for(java.util.Map.Entry<Button,Integer> item:osdButtons.entrySet()){
            Button b=item.getKey();
            if(!OsdPreferences.visible(mask,item.getValue())&&b.hasFocus())pauseButton.requestFocus();
            b.setVisibility(OsdPreferences.visible(mask,item.getValue())?View.VISIBLE:View.GONE);
        }
    }
    private void updateOsdInfo(){
        osdClock.setText(android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date()));
        osdGroup.setText(selected==null?"":selected.group);
        PlaybackController.Snapshot s=playback==null?null:playback.snapshot();
        if(s==null||s.width<=0||s.height<=0){osdFormat.setText("");return;}
        String info=s.width+" × "+s.height;
        if(s.frameRate>0)info+="  ·  "+String.format(java.util.Locale.getDefault(),"%.2f fps",s.frameRate);
        osdFormat.setText(info);
    }
    private void scheduleOsdHide(){
        uiHandler.removeCallbacks(hideControls);
        if(!started||!full||!hasWindowFocus()||osd==null||osd.getVisibility()!=View.VISIBLE)return;
        int seconds=playbackSettings.osdTimeout();
        if(seconds>0)uiHandler.postDelayed(hideControls,seconds*1000L);
    }
    private void moveOsdFocus(int step){
        List<Button> visible=new ArrayList<>();
        for(Button b:osdButtons.keySet())if(b.getVisibility()==View.VISIBLE)visible.add(b);
        int pos=visible.indexOf(getCurrentFocus());
        if(!visible.isEmpty())visible.get(pos<0?0:(pos+step+visible.size())%visible.size()).requestFocus();
    }
    private GradientDrawable buttonBackground(int fill,int outline){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(5));
        d.setStroke(dp(2),outline);return d;
    }
    private void tune(Channel c){tune(c,true);}
    private void tune(Channel c,boolean autoplay){
        selected=c;title.setText(c.name);
        osdTitle.setText(c.number.isEmpty()?c.name:c.number+"  "+c.name);
        if(playback==null)playback=new PlaybackController(this,playerView,playbackSettings,this::onPlaybackState);
        refreshController.newSource();
        playback.play(c,autoplay);
        if(full&&(playbackSettings.osdOnTune()||osd.getVisibility()==View.VISIBLE))showOsd(false);
    }
    private void onPlaybackState(PlaybackController.State state,int attempt){
        int res;
        switch(state){
            case CONNECTING:res=R.string.player_connecting;break;
            case BUFFERING:res=R.string.player_buffering;break;
            case PLAYING:res=R.string.player_live;break;
            case PAUSED:res=R.string.player_paused;break;
            case RETRYING:res=R.string.player_reconnecting;break;
            case ERROR:res=R.string.player_error;break;
            default:res=R.string.player_idle;
        }
        String text=getString(res);
        if(state==PlaybackController.State.ERROR)refreshController.idle();
        if(state==PlaybackController.State.RETRYING)text+=" ("+attempt+"/5)";
        osdState.setText(text);status.setText(text);
        pauseButton.setText(state==PlaybackController.State.ERROR?R.string.player_retry:
            state==PlaybackController.State.PAUSED?R.string.player_play:R.string.player_pause);
        boolean busy=state==PlaybackController.State.CONNECTING||state==PlaybackController.State.BUFFERING||
            state==PlaybackController.State.RETRYING||state==PlaybackController.State.ERROR;
        videoMessage.setText(text);videoMessage.setVisibility(busy?View.VISIBLE:View.GONE);
    }
    private void showOsd(boolean focus){
        if(!full)return;
        osd.setVisibility(View.VISIBLE);
        if(focus){osdActions.setVisibility(View.VISIBLE);pauseButton.requestFocus();}
        else if(!osdActions.hasFocus())osdActions.setVisibility(View.GONE);
        updateOsdInfo();uiHandler.removeCallbacks(osdTick);uiHandler.postDelayed(osdTick,1000);
        scheduleOsdHide();
    }
    private void hideOsd(){
        uiHandler.removeCallbacks(hideControls);uiHandler.removeCallbacks(osdTick);
        osd.setVisibility(View.GONE);
        if(full)videoFrame.requestFocus();
    }
    private void zap(int direction){
        if(shown.isEmpty())return;
        int pos=shown.indexOf(selected);
        if(pos<0)pos=direction>0?-1:0;
        int next=(pos+direction+shown.size())%shown.size();
        if(shown.get(next)==selected&&playback!=null&&playback.state()!=PlaybackController.State.ERROR)return;
        channelList.setSelection(next);tune(shown.get(next));
    }
    private void chooseTrack(int type){
        if(playback==null)return;
        final PlaybackController owner=playback;
        final String sourceId=owner.sourceId();
        final List<PlaybackController.Track> tracks=owner.tracks(type);
        final String[] names=new String[tracks.size()+1];
        names[0]=getString(type==C.TRACK_TYPE_TEXT?R.string.player_off:R.string.player_auto);
        int checked=0;
        for(int i=0;i<tracks.size();i++){names[i+1]=tracks.get(i).label;if(tracks.get(i).selected)checked=i+1;}
        new AlertDialog.Builder(this).setTitle(type==C.TRACK_TYPE_TEXT?R.string.player_subtitles:R.string.player_audio)
            .setSingleChoiceItems(names,checked,(d,which)->{
                if(playback==owner&&SourceSelection.isCurrent(owner.sourceId(),sourceId)){
                    if(which==0&&type==C.TRACK_TYPE_AUDIO)playback.autoAudio();
                    else playback.select(type,which==0?null:tracks.get(which-1));
                }
                d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void choosePlaybackSettings(){
        final String[] items={getString(R.string.player_buffer),getString(R.string.player_picture),
            getString(R.string.player_afr)+": "+getString(playbackSettings.afrEnabled()?R.string.player_afr_on:R.string.player_afr_off),
            getString(R.string.player_audio_output)+": "+getString(audioModeLabel(playbackSettings.audioOutput())),
            getString(R.string.player_preferred_audio)+": "+getString(languageLabel(playbackSettings.audioLanguage())),
            getString(R.string.player_preferred_subtitles)+": "+getString(languageLabel(playbackSettings.subtitleLanguage())),
            getString(R.string.player_osd_settings)};
        new AlertDialog.Builder(this).setTitle(R.string.player_settings)
            .setItems(items,(d,which)->{
                switch(which){
                    case 0:chooseBuffer();break;
                    case 1:choosePicture();break;
                    case 2:chooseAfr();break;
                    case 3:chooseAudioOutput();break;
                    case 4:choosePreferredLanguage(false);break;
                    case 5:choosePreferredLanguage(true);break;
                    case 6:chooseOsdSettings();break;
                }
            })
            .setNegativeButton(android.R.string.cancel,null).show();
    }
    private String timeoutLabel(int seconds){return seconds==0?getString(R.string.player_osd_manual):getString(R.string.player_osd_seconds,seconds);}
    private void chooseOsdSettings(){
        final String[] items={
            getString(R.string.player_osd_timeout)+": "+timeoutLabel(playbackSettings.osdTimeout()),
            getString(R.string.player_osd_opacity)+": "+playbackSettings.osdOpacity()+"%",
            getString(R.string.player_osd_buttons),
            getString(R.string.player_osd_on_tune)+": "+getString(playbackSettings.osdOnTune()?R.string.player_afr_on:R.string.player_afr_off)};
        new AlertDialog.Builder(this).setTitle(R.string.player_osd_settings).setItems(items,(d,which)->{
            switch(which){
                case 0:chooseOsdTimeout();break;
                case 1:chooseOsdOpacity();break;
                case 2:chooseOsdButtons();break;
                case 3:chooseOsdOnTune();break;
            }
        }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void chooseOsdTimeout(){
        final int[] values={3,5,10,15,0};final String[] names=new String[values.length];int checked=0;
        for(int i=0;i<values.length;i++){names[i]=timeoutLabel(values[i]);if(values[i]==playbackSettings.osdTimeout())checked=i;}
        new AlertDialog.Builder(this).setTitle(R.string.player_osd_timeout).setSingleChoiceItems(names,checked,(d,which)->{
            playbackSettings.setOsdTimeout(values[which]);d.dismiss();scheduleOsdHide();
        }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void chooseOsdOpacity(){
        final int[] values={60,80,95,100};final String[] names={"60%","80%","95%","100%"};int checked=0;
        for(int i=0;i<values.length;i++)if(values[i]==playbackSettings.osdOpacity())checked=i;
        new AlertDialog.Builder(this).setTitle(R.string.player_osd_opacity).setSingleChoiceItems(names,checked,(d,which)->{
            playbackSettings.setOsdOpacity(values[which]);applyOsdPreferences();d.dismiss();
        }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void chooseOsdButtons(){
        final int[] bits={OsdPreferences.PREVIOUS,OsdPreferences.NEXT,OsdPreferences.AUDIO,OsdPreferences.SUBTITLES,OsdPreferences.INFO};
        final String[] names={getString(R.string.player_previous),getString(R.string.player_next),getString(R.string.player_audio),
            getString(R.string.player_subtitles),getString(R.string.player_info)};
        final int[] mask={playbackSettings.osdActions()};boolean[] checked=new boolean[bits.length];
        for(int i=0;i<bits.length;i++)checked[i]=OsdPreferences.visible(mask[0],bits[i]);
        new AlertDialog.Builder(this).setTitle(R.string.player_osd_buttons).setMultiChoiceItems(names,checked,(d,which,on)->{
            if(on)mask[0]|=bits[which];else mask[0]&=~bits[which];
        }).setPositiveButton(android.R.string.ok,(d,w)->{
            playbackSettings.setOsdActions(mask[0]);applyOsdPreferences();
        }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void chooseOsdOnTune(){
        String[] names={getString(R.string.player_afr_off),getString(R.string.player_afr_on)};
        new AlertDialog.Builder(this).setTitle(R.string.player_osd_on_tune)
            .setSingleChoiceItems(names,playbackSettings.osdOnTune()?1:0,(d,which)->{
                playbackSettings.setOsdOnTune(which==1);d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private int audioModeLabel(AudioOutputMode mode){
        return mode==AudioOutputMode.PCM?R.string.player_audio_pcm:R.string.player_audio_passthrough;
    }
    private int languageLabel(TrackLanguage language){
        switch(language){
            case RUSSIAN:return R.string.player_lang_ru;
            case GERMAN:return R.string.player_lang_de;
            case ENGLISH:return R.string.player_lang_en;
            case OFF:return R.string.player_lang_off;
            default:return R.string.player_auto;
        }
    }
    private void chooseAudioOutput(){
        final AudioOutputMode[] modes=AudioOutputMode.values();
        final String[] items=new String[modes.length];
        for(int i=0;i<modes.length;i++)items[i]=getString(audioModeLabel(modes[i]));
        new AlertDialog.Builder(this).setTitle(R.string.player_audio_output)
            .setSingleChoiceItems(items,playbackSettings.audioOutput().ordinal(),(d,which)->{
                AudioOutputMode next=modes[which];
                playbackSettings.setAudioOutput(next);
                if(playback!=null)playback.setAudioOutput(next);
                d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void choosePreferredLanguage(boolean subtitle){
        final TrackLanguage[] modes=subtitle?TrackLanguage.values():new TrackLanguage[]{
            TrackLanguage.AUTO,TrackLanguage.RUSSIAN,TrackLanguage.GERMAN,TrackLanguage.ENGLISH};
        final String[] items=new String[modes.length];
        TrackLanguage selected=subtitle?playbackSettings.subtitleLanguage():playbackSettings.audioLanguage();
        int checked=0;
        for(int i=0;i<modes.length;i++){
            items[i]=getString(languageLabel(modes[i]));
            if(modes[i]==selected)checked=i;
        }
        new AlertDialog.Builder(this).setTitle(subtitle?R.string.player_preferred_subtitles:R.string.player_preferred_audio)
            .setSingleChoiceItems(items,checked,(d,which)->{
                TrackLanguage next=modes[which];
                if(subtitle){playbackSettings.setSubtitleLanguage(next);if(playback!=null)playback.setSubtitleLanguage(next);}
                else{playbackSettings.setAudioLanguage(next);if(playback!=null)playback.setAudioLanguage(next);}
                d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void chooseAfr(){
        final String[] items={getString(R.string.player_afr_off),getString(R.string.player_afr_on)};
        new AlertDialog.Builder(this).setTitle(R.string.player_afr)
            .setSingleChoiceItems(items,playbackSettings.afrEnabled()?1:0,(d,which)->{
                playbackSettings.setAfrEnabled(which==1);updateAfrSession();d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void updateAfrSession(){
        uiHandler.removeCallbacks(refreshTick);
        boolean active=started&&full&&playbackSettings.afrEnabled();
        refreshController.setActive(active);
        if(active)uiHandler.post(refreshTick);
    }
    private String hz(float value){
        return value>0?String.format(java.util.Locale.getDefault(),"%.3f Hz",value):getString(R.string.player_unknown);
    }
    private void applyPictureMode(){
        if(playerView==null)return;
        switch(pictureMode){
            case FIT_WIDTH:playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH);break;
            case FIT_HEIGHT:playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT);break;
            case ZOOM:playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);break;
            case STRETCH:playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FILL);break;
            default:playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }
    }
    private void choosePicture(){
        final PictureMode[] modes=PictureMode.values();
        final String[] names={getString(R.string.player_fit),getString(R.string.player_fit_width),
            getString(R.string.player_fit_height),getString(R.string.player_zoom),getString(R.string.player_stretch)};
        new AlertDialog.Builder(this).setTitle(R.string.player_picture)
            .setSingleChoiceItems(names,pictureMode.ordinal(),(d,which)->{
                pictureMode=modes[which];playbackSettings.setPictureMode(pictureMode);applyPictureMode();d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private int bufferLabel(BufferProfile profile){
        switch(profile){
            case FAST:return R.string.player_fast;
            case STABLE:return R.string.player_stable;
            case AUTO:return R.string.player_auto;
            default:return R.string.player_balanced;
        }
    }
    private void chooseBuffer(){
        final BufferProfile[] profiles=BufferProfile.values();
        final String[] names=new String[profiles.length];
        for(int i=0;i<profiles.length;i++)names[i]=getString(bufferLabel(profiles[i]));
        new AlertDialog.Builder(this).setTitle(R.string.player_buffer)
            .setSingleChoiceItems(names,bufferProfile.ordinal(),(d,which)->{
                bufferProfile=profiles[which];
                playbackSettings.setBufferProfile(bufferProfile);
                if(playback!=null)playback.setProfile(bufferProfile);
                d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private String playbackInfoText(){
        PlaybackController.Snapshot s=playback.snapshot();
        PlaybackController.Diagnostics d=playback.diagnostics();
        String unknown=getString(R.string.player_unknown);
        String resolution=s.width>0&&s.height>0?s.width+" × "+s.height:unknown;
        String fps=s.frameRate>0?String.format(java.util.Locale.getDefault(),"%.2f",s.frameRate):unknown;
        String bitrate=s.bitrate>0?String.format(java.util.Locale.getDefault(),"%.2f Mbit/s",s.bitrate/1000000.0):unknown;
        String buffer=String.format(java.util.Locale.getDefault(),"%.1f s",s.bufferedMs/1000.0);
        return getString(R.string.player_resolution)+": "+resolution+"\n"+
            getString(R.string.player_fps)+": "+fps+"\n"+
            getString(R.string.player_codec)+": "+(s.codec.isEmpty()?unknown:s.codec)+"\n"+
            getString(R.string.player_bitrate)+": "+bitrate+"\n"+
            getString(R.string.player_buffer)+": "+buffer+"\n"+
            getString(R.string.player_buffer_profile)+": "+getString(bufferLabel(playback.activeProfile()))+"\n"+
            getString(R.string.player_attempts)+": "+s.attempts+"\n"+
            getString(R.string.player_display_hz)+": "+hz(refreshController.actualHz())+"\n"+
            getString(R.string.player_requested_hz)+": "+hz(refreshController.requestedHz())+"\n"+
            getString(R.string.player_audio_output)+": "+getString(audioModeLabel(playback.audioOutput()))+"\n"+
            getString(R.string.player_network_rate)+": "+(d.networkBps<0?unknown:String.format(java.util.Locale.getDefault(),"%.2f Mbit/s",d.networkBps/1000000.0))+"\n"+
            getString(R.string.player_downloaded)+": "+String.format(java.util.Locale.getDefault(),"%.2f MiB",d.bytes/1048576.0)+"\n"+
            getString(R.string.player_first_frame)+": "+(d.firstFrameMs<0?unknown:d.firstFrameMs+" ms")+"\n"+
            getString(R.string.player_zap_time)+": "+(d.tuneFirstFrameMs<0?unknown:d.tuneFirstFrameMs+" ms")+"\n"+
            getString(R.string.player_video_decoder)+": "+(d.videoDecoder.isEmpty()?unknown:d.videoDecoder)+"\n"+
            getString(R.string.player_audio_decoder)+": "+(d.audioDecoder.isEmpty()?unknown:d.audioDecoder)+"\n"+
            getString(R.string.player_audio_codec)+": "+(d.audioCodec.isEmpty()?unknown:d.audioCodec)+"\n"+
            getString(R.string.player_audio_language)+": "+(d.audioLanguage.isEmpty()?unknown:d.audioLanguage)+"\n"+
            getString(R.string.player_sample_rate)+": "+(d.sampleRate>0?d.sampleRate+" Hz":unknown)+"\n"+
            getString(R.string.player_audio_channels)+": "+(d.channels>0?String.valueOf(d.channels):unknown)+"\n"+
            getString(R.string.player_dropped_frames)+": "+d.droppedFrames+"\n"+
            getString(R.string.player_audio_underruns)+": "+d.audioUnderruns;
    }
    private void showPlaybackInfo(){
        if(playback==null||streamInfoDialog!=null)return;
        streamInfoDialog=new AlertDialog.Builder(this).setTitle(R.string.player_info)
            .setMessage(playbackInfoText()).setPositiveButton(android.R.string.ok,null).create();
        streamInfoDialog.setOnDismissListener(dialog->{
            uiHandler.removeCallbacks(diagnosticsTick);streamInfoDialog=null;
        });
        streamInfoDialog.show();uiHandler.postDelayed(diagnosticsTick,1000);
    }
    private boolean consume(int key){
        handledKeys.add(key);return true;
    }
    private void remoteZap(int direction,KeyEvent event){
        long now=SystemClock.elapsedRealtime();
        // Keep individual clicks immediate; throttle held-key repeats only.
        if(event.getRepeatCount()==0||now-lastZapAt>=250){lastZapAt=now;zap(direction);}
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        int key=event.getKeyCode();
        if(event.getAction()==KeyEvent.ACTION_UP){blockedRepeats.remove(key);if(handledKeys.remove(key))return true;}
        if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
            // A new physical press must not inherit a missed key-up from a dialog or focus loss.
            handledKeys.remove(key);blockedRepeats.remove(key);
        }
        if(event.getAction()==KeyEvent.ACTION_DOWN&&blockedRepeats.contains(key))return true;
        if(full&&event.getAction()==KeyEvent.ACTION_DOWN){
            if(handledKeys.contains(key)&&key!=KeyEvent.KEYCODE_CHANNEL_UP&&key!=KeyEvent.KEYCODE_CHANNEL_DOWN&&
                key!=KeyEvent.KEYCODE_DPAD_UP&&key!=KeyEvent.KEYCODE_DPAD_DOWN&&key!=KeyEvent.KEYCODE_DPAD_LEFT&&key!=KeyEvent.KEYCODE_DPAD_RIGHT)return true;
            if(osd.hasFocus()){
                scheduleOsdHide();
                if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT){
                    moveOsdFocus(key==KeyEvent.KEYCODE_DPAD_LEFT?-1:1);return consume(key);
                }
                if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                    if(key==KeyEvent.KEYCODE_DPAD_UP&&event.getRepeatCount()==0)hideOsd();blockedRepeats.add(key);return consume(key);
                }
            }
            if(key==KeyEvent.KEYCODE_CHANNEL_UP||key==KeyEvent.KEYCODE_CHANNEL_DOWN){
                remoteZap(key==KeyEvent.KEYCODE_CHANNEL_UP?1:-1,event);return consume(key);
            }
            if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY){
                if(playback!=null&&event.getRepeatCount()==0){
                    if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)playback.togglePause();
                    else playback.setPaused(key==KeyEvent.KEYCODE_MEDIA_PAUSE);
                }
                showOsd(false);return consume(key);
            }
            if(!osd.hasFocus()){
                if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                    remoteZap(key==KeyEvent.KEYCODE_DPAD_UP?1:-1,event);return consume(key);
                }
                if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||
                    key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT){
                    if(event.getRepeatCount()==0)showOsd(true);blockedRepeats.add(key);return consume(key);
                }
            }
            // The focus may have moved to an OSD button after the first key-down.
            if(handledKeys.contains(key))return true;
        }
        return super.dispatchKeyEvent(event);
    }
    private ArrayAdapter<String> rows(List<String> strings) {
        return new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, strings) {
            @Override public View getView(int position, View convert, android.view.ViewGroup parent) {
                TextView text = (TextView) super.getView(position, convert, parent);
                text.setTextColor(color(R.color.text_primary));
                text.setTextSize(17);
                text.setMinHeight(dp(52));
                text.setSingleLine(true);
                text.setEllipsize(android.text.TextUtils.TruncateAt.END);
                return text;
            }
        };
    }
    private void loadPlaylist() {
        final String url = source.getText().toString().trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) { status.setText(R.string.invalid_url); return; }
        load.setEnabled(false);
        status.setText(R.string.loading);
        io.execute(() -> {
            try {
                List<Channel> parsed = new PlaylistClient().load(url);
                if (parsed.isEmpty()) throw new IllegalArgumentException("Empty playlist");
                database.replace(url, parsed);
                List<Channel> list = database.readAll();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    load.setEnabled(true);
                    status.setText("");
                    showChannels(list);
                    groupList.requestFocus();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    load.setEnabled(true);
                    status.setText(R.string.load_failed);
                });
            }
        });
    }
    private void showChannels(List<Channel> channels) {
        all.clear(); all.addAll(channels);
        groups.clear(); groups.add(getString(R.string.all_channels));
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (Channel c : all) if (!c.group.isEmpty()) unique.add(c.group);
        groups.addAll(unique);
        groupList.setAdapter(rows(groups));
        showGroup(0);
    }
    private void showGroup(int pos) {
        shown.clear();
        List<String> names = new ArrayList<>();
        for (Channel c : all) {
            if (pos == 0 || groups.get(pos).equals(c.group)) {
                shown.add(c); names.add(c.name);
            }
        }
        channelList.setAdapter(rows(names));
        if (shown.isEmpty()) status.setText(R.string.no_channels);
        else status.setText("");
    }
    private void setFull(boolean value) {
        full = value;
        int visibility = value ? View.GONE : View.VISIBLE;
        groupPanel.setVisibility(visibility);
        channelPanel.setVisibility(visibility);
        toolbar.setVisibility(visibility);
        title.setVisibility(visibility);
        status.setVisibility(visibility);
        root.setPadding(value ? 0 : dp(18), value ? 0 : dp(14), value ? 0 : dp(18), value ? 0 : dp(14));
        updateAfrSession();
        if(value){videoFrame.requestFocus();if(playbackSettings.osdOnTune())showOsd(false);}else{hideOsd();channelList.requestFocus();}
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)scheduleOsdHide();else{
            uiHandler.removeCallbacks(hideControls);handledKeys.clear();blockedRepeats.clear();
        }
    }
    @Override public void onBackPressed() {
        if(full&&osd.getVisibility()==View.VISIBLE)hideOsd();
        else if(full)setFull(false);else super.onBackPressed();
    }
    @Override protected void onStart(){
        super.onStart();
        started=true;
        if(selected!=null&&playback==null)tune(selected,resumeAutoplay);
        updateAfrSession();
    }
    @Override protected void onStop() {
        started=false;updateAfrSession();
        uiHandler.removeCallbacks(diagnosticsTick);
        if(streamInfoDialog!=null)streamInfoDialog.dismiss();
        hideOsd();
        handledKeys.clear();blockedRepeats.clear();
        if (playback != null) {
            resumeAutoplay=playback.wantsPlayback();playback.release();playback=null;
        }
        super.onStop();
    }
    @Override protected void onDestroy() {
        io.execute(() -> database.close());
        io.shutdown();
        super.onDestroy();
    }
}
