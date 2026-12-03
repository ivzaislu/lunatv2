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
    private FrameLayout videoFrame;
    private LinearLayout osd;
    private TextView osdTitle, osdState, videoMessage;
    private Button pauseButton;
    private final Handler uiHandler=new Handler(Looper.getMainLooper());
    private final Runnable hideControls=()->hideOsd();
    private BufferProfile bufferProfile=BufferProfile.BALANCED;
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private int color(int res) { return getColor(res); }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        database = new ChannelDb(getApplicationContext());
        try { bufferProfile=BufferProfile.valueOf(getPreferences(MODE_PRIVATE).getString("buffer_profile","BALANCED")); }
        catch(IllegalArgumentException ignored) { bufferProfile=BufferProfile.BALANCED; }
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
        osd=column();osd.setPadding(dp(20),dp(10),dp(20),dp(12));
        osd.setBackgroundColor(0xF221282D);
        osdTitle=label("",25,color(R.color.text_primary));osd.addView(osdTitle);
        osdState=label("",15,color(R.color.accent));osd.addView(osdState);
        LinearLayout row=new LinearLayout(this);
        osd.addView(row,new LinearLayout.LayoutParams(-1,dp(54)));
        action(row,R.string.player_previous,()->zap(-1));
        pauseButton=action(row,R.string.player_pause,()->{if(playback!=null)playback.togglePause();});
        action(row,R.string.player_next,()->zap(1));
        action(row,R.string.player_audio,()->chooseTrack(C.TRACK_TYPE_AUDIO));
        action(row,R.string.player_subtitles,()->chooseTrack(C.TRACK_TYPE_TEXT));
        action(row,R.string.player_buffer,()->chooseBuffer());
        action(row,R.string.player_guide,()->setFull(false));
        videoFrame.addView(osd,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        osd.setVisibility(View.GONE);
    }
    private Button action(LinearLayout row,int label,Runnable click){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextSize(13);
        b.setSingleLine(true);b.setTextColor(color(R.color.text_primary));b.setFocusable(true);
        StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused},buttonBackground(0xFF007D75,color(R.color.accent)));
        background.addState(new int[]{},buttonBackground(color(R.color.card),color(R.color.card)));
        b.setBackground(background);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);
        lp.setMargins(dp(3),0,dp(3),0);
        row.addView(b,lp);
        b.setOnClickListener(v->{uiHandler.removeCallbacks(hideControls);click.run();});
        return b;
    }
    private GradientDrawable buttonBackground(int fill,int outline){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(5));
        d.setStroke(dp(2),outline);return d;
    }
    private void tune(Channel c){
        selected=c;title.setText(c.name);
        osdTitle.setText(c.number.isEmpty()?c.name:c.number+"  "+c.name);
        if(playback==null)playback=new PlaybackController(this,playerView,bufferProfile,this::onPlaybackState);
        playback.play(c);
        if(full)showOsd(false);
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
        osd.setVisibility(View.VISIBLE);uiHandler.removeCallbacks(hideControls);
        if(focus)pauseButton.requestFocus();
        else if(!osd.hasFocus())uiHandler.postDelayed(hideControls,5000);
    }
    private void hideOsd(){
        uiHandler.removeCallbacks(hideControls);
        osd.setVisibility(View.GONE);
        if(full)videoFrame.requestFocus();
    }
    private void zap(int direction){
        if(shown.isEmpty())return;
        int pos=shown.indexOf(selected);
        if(pos<0)pos=direction>0?-1:0;
        int next=(pos+direction+shown.size())%shown.size();
        channelList.setSelection(next);tune(shown.get(next));
    }
    private void chooseTrack(int type){
        if(playback==null)return;
        final List<PlaybackController.Track> tracks=playback.tracks(type);
        final String[] names=new String[tracks.size()+1];
        names[0]=getString(type==C.TRACK_TYPE_TEXT?R.string.player_off:R.string.player_auto);
        int checked=0;
        for(int i=0;i<tracks.size();i++){names[i+1]=tracks.get(i).label;if(tracks.get(i).selected)checked=i+1;}
        new AlertDialog.Builder(this).setTitle(type==C.TRACK_TYPE_TEXT?R.string.player_subtitles:R.string.player_audio)
            .setSingleChoiceItems(names,checked,(d,which)->{
                if(playback!=null){
                    if(which==0&&type==C.TRACK_TYPE_AUDIO)playback.autoAudio();
                    else playback.select(type,which==0?null:tracks.get(which-1));
                }
                d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    private void chooseBuffer(){
        final BufferProfile[] profiles=BufferProfile.values();
        final String[] names={getString(R.string.player_fast),getString(R.string.player_balanced),getString(R.string.player_stable)};
        new AlertDialog.Builder(this).setTitle(R.string.player_buffer)
            .setSingleChoiceItems(names,bufferProfile.ordinal(),(d,which)->{
                bufferProfile=profiles[which];
                getPreferences(MODE_PRIVATE).edit().putString("buffer_profile",bufferProfile.name()).apply();
                if(playback!=null)playback.setProfile(bufferProfile);
                d.dismiss();
            }).setNegativeButton(android.R.string.cancel,null).show();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(full&&event.getAction()==KeyEvent.ACTION_DOWN){
            int key=event.getKeyCode();
            if(key==KeyEvent.KEYCODE_CHANNEL_UP||key==KeyEvent.KEYCODE_CHANNEL_DOWN){
                zap(key==KeyEvent.KEYCODE_CHANNEL_UP?1:-1);return true;
            }
            if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY){
                if(playback!=null&&event.getRepeatCount()==0) {
                    if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||
                        (key==KeyEvent.KEYCODE_MEDIA_PAUSE&&playback.state()!=PlaybackController.State.PAUSED)||
                        (key==KeyEvent.KEYCODE_MEDIA_PLAY&&playback.state()==PlaybackController.State.PAUSED))playback.togglePause();
                }
                showOsd(false);return true;
            }
            if(!osd.hasFocus()){
                if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                    zap(key==KeyEvent.KEYCODE_DPAD_UP?1:-1);return true;
                }
                if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||
                    key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT){
                    if(event.getRepeatCount()==0)showOsd(true);return true;
                }
            }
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
        if(value){videoFrame.requestFocus();showOsd(false);}else{hideOsd();channelList.requestFocus();}
    }
    @Override public void onBackPressed() {
        if(full&&osd.getVisibility()==View.VISIBLE)hideOsd();
        else if(full)setFull(false);else super.onBackPressed();
    }
    @Override protected void onStart(){
        super.onStart();
        if(selected!=null&&playback==null)tune(selected);
    }
    @Override protected void onStop() {
        uiHandler.removeCallbacks(hideControls);
        if (playback != null) { playback.release(); playback = null; }
        super.onStop();
    }
    @Override protected void onDestroy() {
        io.execute(() -> database.close());
        io.shutdown();
        super.onDestroy();
    }
}
