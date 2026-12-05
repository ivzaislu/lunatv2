package app.lunatv.player;

import android.app.Activity;
import android.content.Intent;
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
import app.lunatv.player.data.SourceService;
import app.lunatv.player.data.CatalogueProgress;
import app.lunatv.player.ui.CatalogueProgressText;
import app.lunatv.player.data.EpgSettings;
import app.lunatv.player.data.EpgActionPolicy;
import app.lunatv.player.data.EpgCoordinator;
import app.lunatv.player.model.EpgProgramme;
import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.EpgFeedInfo;
import app.lunatv.player.model.EpgChannel;
import app.lunatv.player.model.EpgMatch;
import app.lunatv.player.data.AppServices;
import app.lunatv.player.data.AppearanceSettings;
import app.lunatv.player.data.AppLanguage;
import app.lunatv.player.data.RemoteSettings;
import app.lunatv.player.playback.RemoteBinding;
import app.lunatv.player.ui.GuideDensity;
import app.lunatv.player.data.HistoryService;
import app.lunatv.player.model.HistoryEntry;
import app.lunatv.player.playback.HistoryGate;
import app.lunatv.player.ui.SettingsPanel;
import app.lunatv.player.ui.GuideGridView;
import app.lunatv.player.ui.ChannelNavigation;
import app.lunatv.player.ui.ChannelContextTarget;
import app.lunatv.player.ui.ChannelDrawer;
import app.lunatv.player.ui.ChannelOkPress;
import app.lunatv.player.ui.DrawerKeyPolicy;
import app.lunatv.player.ui.ProgrammeDetailsView;
import java.util.concurrent.Future;
import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import app.lunatv.player.model.StoredChannel;
import app.lunatv.player.model.StoredSource;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.SourceConfiguration;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Collections;
import java.util.UUID;
import app.lunatv.player.model.Channel;
import app.lunatv.player.playback.PlaybackController;
import app.lunatv.player.playback.TimeshiftService;
import app.lunatv.player.playback.TimeshiftPlayback;
import app.lunatv.player.playback.TimeshiftNavigation;
import app.lunatv.player.data.TimeshiftSettings;
import android.widget.SeekBar;
import java.util.ArrayList;
import app.lunatv.player.playback.RemotePressState;
import app.lunatv.player.playback.LiveCataloguePolicy;
import android.os.SystemClock;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@UnstableApi
public final class MainActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService guideIo=Executors.newSingleThreadExecutor();
    private final ExecutorService guideReadIo=Executors.newSingleThreadExecutor();
    private final ChannelNavigation navigation=new ChannelNavigation();
    private final Map<String,Channel> displays=new java.util.LinkedHashMap<>();
    private final List<Channel> shown = new ArrayList<>();
    private List<ChannelNavigation.Group> groups=Collections.emptyList();
    private ArrayAdapter<String> groupAdapter;
    private ListView groupList;
    private LinearLayout groupPanel, root, toolbar, rightPanel, previewDetails,guideArea;
    private GuideGridView guideGrid;
    private ProgrammeDetailsView focusedProgramme;
    private Future<?> viewportTask;
    private final ExecutorService viewportIo=Executors.newSingleThreadExecutor();
    private SettingsPanel settingsPanel;
    private ChannelDrawer channelDrawer;
    private final Map<Channel,StoredChannel> channelRows=new IdentityHashMap<>();
    private StoredChannel selectedRow;
    private SourceService sources;
    private HistoryService history;
    private AppearanceSettings appearance;
    private RemoteSettings remote;
    private final HistoryGate historyGate=new HistoryGate();
    private List<StoredSource> sourceRegistry=Collections.emptyList();
    private boolean registryLoaded,sourceEditLoading;
    private final app.lunatv.player.ui.CatalogueRecovery catalogueRecovery=new app.lunatv.player.ui.CatalogueRecovery();
    private Button retryCatalogue;
    private android.content.SharedPreferences liveNavigationPrefs;
    private boolean startupNavigationPending=true;
    private String lastLiveIdentity;
    private List<StoredChannel> editorRows=Collections.emptyList();
    private String editorSource,editorQuery="";
    private boolean editorHiddenOnly;
    private EpgCoordinator guide;
    private EpgSettings epgSettings;
    private TextView guideProgramme,osdProgramme;
    private String liveProgrammeText="";
    private boolean guideBusy,guidePending,guideLookupBusy,guideForcePending;
    private final Map<String,app.lunatv.player.data.EpgSync.Result> guidePassResults=new java.util.HashMap<>();
    private List<EpgFeedInfo> guideRegistry=Collections.emptyList();
    private boolean guideRegistryLoaded;
    private long guideSelection;
    private final Runnable guideAutoTick=new Runnable(){
        @Override public void run(){
            if(!started)return;
            // Publish the initial Live catalogue before starting a potentially large automatic EPG import.
            if(!registryLoaded||startupNavigationPending){uiHandler.postDelayed(this,1000L);return;}
            requestGuideUpdate(false,false);uiHandler.postDelayed(this,15*60*1000L);
        }
    };
    private final Runnable guideLookupTick=new Runnable(){
        @Override public void run(){if(!started)return;lookupProgramme();if(!full)guideGrid.invalidate();uiHandler.postDelayed(this,30000L);}
    };
    private Button refreshSources,favoriteButton,channelContextButton;
    private TextView status, title;
    private PlayerView playerView;
    private PlaybackController playback;
    private Channel selected;
    private Button load;
    private boolean full;
    private boolean focusAfterLiveLoss;
    private final RemotePressState remotePress=new RemotePressState();
    private long lastZapAt;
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
    private TimeshiftService timeshift;
    private TimeshiftSettings timeshiftSettings;
    private TimeshiftPlayback timeshiftPlayback;
    private Channel capturedStream;
    private long timeshiftToken;
    private final TimeshiftNavigation timeshiftNavigation=new TimeshiftNavigation();
    private boolean timeshiftDragging;
    private LinearLayout timeshiftPanel;
    private TextView timeshiftText;
    private SeekBar timeshiftTimeline;
    private Button timeshiftBack;
    private AlertDialog timeshiftSettingsDialog;
    private app.lunatv.player.ui.DvrSettingsPanel dvrSettingsUi;
    private final Runnable timeshiftTick=new Runnable(){
        @Override public void run(){
            if(!started)return;
            updateTimeshiftUi();
            if(timeshiftPlayback!=null&&playback!=null){
                TimeshiftService.Status buffer=timeshift.status();
                if(playback.state()==PlaybackController.State.ENDED)timeshiftNavigation.ended();
                TimeshiftNavigation.Request request=timeshiftNavigation.continuation(buffer.endMs,buffer.phase==TimeshiftService.Phase.FULL);
                if(request!=null)requestTimeshift(request,buffer);
            }
            uiHandler.postDelayed(this,1000);
        }
    };
    private final Handler uiHandler=new Handler(Looper.getMainLooper());
    private final Runnable hideControls=()->hideOsd();
    private PlaybackSettings playbackSettings;
    private BufferProfile bufferProfile;
    private PictureMode pictureMode;
    private DisplayRefreshController refreshController;
    private boolean started,playbackForeground;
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
    @Override protected void attachBaseContext(android.content.Context base){
        AppearanceSettings preferences=new AppearanceSettings(base.getSharedPreferences("appearance",MODE_PRIVATE));
        java.util.Locale locale=preferences.language().locale();
        if(locale==null){super.attachBaseContext(base);return;}
        android.content.res.Configuration config=new android.content.res.Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);config.setLayoutDirection(locale);
        super.attachBaseContext(base.createConfigurationContext(config));
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);android.util.Log.i("LunaCatalogue","Main create restored="+(state!=null));
        readReminderIntent(getIntent());if(state!=null&&!reminderLaunch.pending())reminderLaunch.request(state.getString("reminder_source"),state.getString("reminder_key"));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        AppServices services=AppServices.get(this);
        timeshift=services.timeshift;timeshiftSettings=services.timeshiftSettings;
        sources=services.sources;guide=services.guide;epgSettings=services.epgSettings;history=services.history;appearance=services.appearance;remote=services.remote;
        liveNavigationPrefs=getSharedPreferences("live_navigation",MODE_PRIVATE);
        lastLiveIdentity=liveNavigationPrefs.getString("last_live",null);
        playbackSettings=new PlaybackSettings(getSharedPreferences("playback",MODE_PRIVATE),getPreferences(MODE_PRIVATE));
        bufferProfile=playbackSettings.bufferProfile();
        pictureMode=playbackSettings.pictureMode();
        refreshController=new DisplayRefreshController(this);
        makeUi();applyAppearance();title.setText(R.string.loading);status.setText(R.string.loading);
        readInitialCatalogue();
        if(reminderLaunch.pending())requestReminderCatalogue();
    }
    private void readInitialCatalogue(){
        if(isDestroyed()||isFinishing())return;
        long ticket=catalogueRecovery.begin(registryLoaded);
        if(ticket==0)return;
        if(!registryLoaded){title.setText(R.string.loading);status.setText(R.string.loading);}
        io.execute(()->{
            try{
                List<StoredChannel> channels=sources.navigationChannels();
                List<StoredSource> registry=sources.sources();
                runOnUiThread(()->{
                    if(isDestroyed()||!catalogueRecovery.complete(ticket,true)||registryLoaded)return;
                    sourceRegistry=registry;registryLoaded=true;showChannels(channels);settingsPanel.refresh();
                });
            }catch(RuntimeException failure){
                runOnUiThread(()->{
                    if(isDestroyed()||!catalogueRecovery.complete(ticket,false)||registryLoaded)return;
                    title.setText(R.string.load_failed);status.setText(R.string.load_failed);
                    retryCatalogue.setVisibility(View.VISIBLE);
                    if(started&&!full&&!settingsPanel.isOpen()&&!channelDrawer.isOpen())retryCatalogue.requestFocus();
                    android.util.Log.w("LunaCatalogue","navigation read failed; retry available");
                });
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
        View spacer=new View(this);toolbar.addView(spacer,new LinearLayout.LayoutParams(0,1,1));
        load = new Button(this);
        load.setText(R.string.source_add);
        load.setOnClickListener(v -> chooseSource());
        toolbar.addView(load);
        refreshSources=new Button(this);refreshSources.setText(R.string.source_refresh);
        refreshSources.setOnClickListener(v->refreshSources());
        Button searchButton=new Button(this);searchButton.setText(R.string.channels_search);searchButton.setOnClickListener(v->openChannelSearch());toolbar.addView(searchButton);
        favoriteButton=new Button(this);favoriteButton.setAllCaps(false);favoriteButton.setText("☆");
        favoriteButton.setContentDescription(getString(R.string.channels_add_favorite));favoriteButton.setOnClickListener(v->toggleFocusedFavorite());toolbar.addView(favoriteButton);
        favoriteButton.setEnabled(false);
        Button settingsButton=new Button(this);
        settingsButton.setText(R.string.settings_title);
        settingsButton.setOnClickListener(v->openSettings());
        Button vodButton=new Button(this);vodButton.setText(R.string.vod_title);vodButton.setOnClickListener(v->openScreen(new android.content.Intent(this,app.lunatv.player.ui.VodActivity.class)));toolbar.addView(vodButton);
        toolbar.addView(settingsButton);
        Button nowButton=new Button(this);nowButton.setText(R.string.guide_now);
        nowButton.setOnClickListener(v->{guideGrid.showNow();guideGrid.requestFocus();});toolbar.addView(nowButton);
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(60)));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        groupPanel = column();
        groupPanel.setBackgroundColor(color(R.color.panel));
        groupPanel.addView(label(getString(R.string.live_tv), 20, color(R.color.accent)));
        groupList = new ListView(this);
        groupList.setDivider(null);
        groupPanel.addView(groupList, new LinearLayout.LayoutParams(-1, 0, 1));
        rightPanel = column();
        LinearLayout preview=new LinearLayout(this);
        preview.setOrientation(LinearLayout.HORIZONTAL);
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
        preview.addView(videoFrame,new LinearLayout.LayoutParams(0,-1,4));
        previewDetails=column();previewDetails.setBackgroundColor(color(R.color.panel));
        title=label(getString(R.string.empty_guide),20,color(R.color.text_primary));title.setMaxLines(2);
        previewDetails.addView(title);
        guideProgramme=label("",15,color(R.color.text_primary));guideProgramme.setMaxLines(2);
        guideProgramme.setEllipsize(android.text.TextUtils.TruncateAt.END);previewDetails.addView(guideProgramme);
        focusedProgramme=new ProgrammeDetailsView(this);focusedProgramme.setId(View.generateViewId());
        Button programmeInfo=new Button(this);programmeInfo.setId(View.generateViewId());programmeInfo.setText(R.string.guide_details);
        programmeInfo.setOnClickListener(v->showGuideDetails());
        LinearLayout previewActions=new LinearLayout(this);
        previewActions.addView(programmeInfo,new LinearLayout.LayoutParams(0,-2,1));
        channelContextButton=new Button(this);channelContextButton.setText(R.string.channel_manage);
        channelContextButton.setEnabled(false);channelContextButton.setOnClickListener(v->openFocusedChannelContext());
        previewActions.addView(channelContextButton,new LinearLayout.LayoutParams(0,-2,1));
        previewDetails.addView(previewActions);
        status=label("",14,color(R.color.text_secondary));previewDetails.addView(status);
        retryCatalogue=new Button(this);retryCatalogue.setText(R.string.player_retry);
        retryCatalogue.setVisibility(View.GONE);
        retryCatalogue.setOnClickListener(v->{if(started&&!registryLoaded)readInitialCatalogue();});
        previewDetails.addView(retryCatalogue);
        LinearLayout.LayoutParams detailParams=new LinearLayout.LayoutParams(0,-1,6);detailParams.leftMargin=dp(8);
        preview.addView(previewDetails,detailParams);
        rightPanel.addView(preview,new LinearLayout.LayoutParams(-1,0,4));
        guideGrid=new GuideGridView(this,new GuideGridView.Listener(){
            public void request(long ticket,long from,long until,int first,int count){requestViewport(ticket,from,until,first,count);}
            public void focused(int row,EpgProgramme programme,boolean loaded){showFocusedProgramme(row,programme,loaded);}
            public void activated(int row,EpgProgramme programme,boolean live){activateGuideRow(row,programme,live);}
            public void channelContext(int row){openGuideChannelContext(row);}
            public void groups(){focusGroups();}
            public void details(){showGuideDetails();}
            public void focusDetails(){focusedProgramme.requestFocus();}
        });
        guideGrid.setId(View.generateViewId());
        guideGrid.setNextFocusUpId(programmeInfo.getId());
        programmeInfo.setNextFocusDownId(guideGrid.getId());
        programmeInfo.setNextFocusRightId(focusedProgramme.getId());
        programmeInfo.setOnKeyListener((v,key,event)->{
            if(key!=KeyEvent.KEYCODE_DPAD_RIGHT)return false;
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)focusedProgramme.requestFocus();
            return true;
        });
        focusedProgramme.setGuideActions(()->guideGrid.requestFocus(),this::showGuideDetails);
        guideArea=new LinearLayout(this);guideArea.setOrientation(LinearLayout.HORIZONTAL);
        guideArea.addView(guideGrid,new LinearLayout.LayoutParams(0,-1,72));
        LinearLayout.LayoutParams programmeParams=new LinearLayout.LayoutParams(0,-1,28);programmeParams.leftMargin=dp(6);
        guideArea.addView(focusedProgramme,programmeParams);
        LinearLayout.LayoutParams gridParams=new LinearLayout.LayoutParams(-1,0,6);gridParams.topMargin=dp(8);
        rightPanel.addView(guideArea,gridParams);
        content.addView(groupPanel,new LinearLayout.LayoutParams(0,-1,2));
        LinearLayout.LayoutParams body=new LinearLayout.LayoutParams(0,-1,8);body.leftMargin=dp(8);
        content.addView(rightPanel,body);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        groupList.setOnItemClickListener((parent,view,pos,id)->{showGroup(pos);guideGrid.requestFocus();});
        groupList.setOnKeyListener((v,key,event)->{
            if(key!=KeyEvent.KEYCODE_DPAD_RIGHT)return false;
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                int pos=groupList.getSelectedItemPosition();if(pos>=0)showGroup(pos);
                guideGrid.requestFocus();
            }
            return true;
        });
        videoFrame.setOnClickListener(v->{if(selected!=null){if(full)showOsd(true);else setFull(true);}});
        FrameLayout screen=new FrameLayout(this);
        screen.addView(root,new FrameLayout.LayoutParams(-1,-1));
        channelDrawer=new ChannelDrawer(this,screen,root,navigation,guide,epgSettings,new ChannelDrawer.Listener(){
            public void selected(StoredChannel row){playDrawerChannel(row);}
            public void context(StoredChannel row){openDrawerChannelContext(row);}
            public void closed(){if(full)videoFrame.requestFocus();}
            public boolean programme(StoredChannel row,EpgProgramme programme,String text){showArchiveProgramme(row,programme,text);return true;}
        });
        guideGrid.channelArtwork(sources);channelDrawer.channelArtwork(sources);
        settingsPanel=new SettingsPanel(this,screen,root,()->{
            if(settingsPanel.isOpen())uiHandler.removeCallbacks(hideControls);
            else{scheduleOsdHide();restoreFocusAfterLiveLoss();}
        });
        setContentView(screen);
        load.requestFocus();
    }
    private void makeTimeshiftControls(){
        timeshiftPanel=column();timeshiftText=label("",14,color(R.color.accent));timeshiftPanel.addView(timeshiftText);
        timeshiftTimeline=new SeekBar(this);timeshiftTimeline.setMax(10000);timeshiftTimeline.setKeyProgressIncrement(500);
        timeshiftTimeline.setProgressTintList(ColorStateList.valueOf(color(R.color.accent)));
        timeshiftPanel.addView(timeshiftTimeline,new LinearLayout.LayoutParams(-1,dp(36)));
        timeshiftTimeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){timeshiftDragging=true;uiHandler.removeCallbacks(hideControls);}
            public void onStopTrackingTouch(SeekBar bar){timeshiftDragging=false;seekTimeshiftProgress(bar.getProgress());scheduleOsdHide();}
            public void onProgressChanged(SeekBar bar,int progress,boolean user){if(user&&!timeshiftDragging)seekTimeshiftProgress(progress);}
        });
        LinearLayout row=new LinearLayout(this);
        timeshiftBack=timeshiftButton(row,R.string.timeshift_back,()->seekTimeshift(-30000));
        timeshiftButton(row,R.string.timeshift_forward,()->seekTimeshift(30000));
        timeshiftButton(row,R.string.timeshift_refresh,this::refreshTimeshiftRange);
        timeshiftButton(row,R.string.live_tv,this::returnToLive);
        timeshiftPanel.addView(row,new LinearLayout.LayoutParams(-1,dp(44)));osd.addView(timeshiftPanel);
        updateTimeshiftUi();
    }
    private Button timeshiftButton(LinearLayout row,int label,Runnable click){
        Button button=new Button(this);button.setText(label);button.setAllCaps(false);button.setTextSize(14);
        button.setTextColor(color(R.color.text_primary));button.setBackgroundTintList(ColorStateList.valueOf(color(R.color.card)));
        row.addView(button,new LinearLayout.LayoutParams(0,-1,1));button.setOnClickListener(v->{click.run();scheduleOsdHide();});
        button.setOnFocusChangeListener((v,focus)->{if(focus)uiHandler.removeCallbacks(hideControls);});return button;
    }
    private void captureLiveStream(Channel stream){
        if(!started||!timeshiftSettings.enabled())return;
        if(capturedStream!=null&&capturedStream.url.equals(stream.url)&&capturedStream.headers.equals(stream.headers)&&timeshift.status().phase!=TimeshiftService.Phase.ERROR)return;
        capturedStream=stream;timeshiftToken=timeshift.start(stream,timeshiftSettings.limits());updateTimeshiftUi();
    }
    private void stopTimeshift(){
        dismissTimeshiftSettingsDialog();
        timeshiftNavigation.reset();capturedStream=null;
        if(timeshiftPlayback!=null){if(playback!=null)playback.suspend();timeshift.release(timeshiftPlayback);timeshiftPlayback=null;}
        if(timeshift!=null)timeshift.stop();
    }
    private void returnToLive(){
        if(selected==null||playback==null)return;
        timeshiftNavigation.reset();
        TimeshiftPlayback old=timeshiftPlayback;timeshiftPlayback=null;
        if(old!=null){
            playback.suspend();refreshController.newSource();playSelectedLive(selected,true);
            timeshift.release(old);
        }else{
            playback.setPaused(false);
            if(capturedStream!=null&&timeshift.status().phase==TimeshiftService.Phase.ERROR)captureLiveStream(capturedStream);
        }
        updateTimeshiftUi();showOsd(false);
    }
    private void enterTimeshift(long absolute,boolean pause){
        if(playback==null||!timeshiftSettings.enabled())return;
        TimeshiftService.Status buffer=timeshift.status();
        if(buffer.token!=timeshiftToken||!buffer.available()){
            guideToast(buffer.phase==TimeshiftService.Phase.ERROR?R.string.timeshift_error:R.string.timeshift_wait);return;
        }
        long desired=absolute<0?Math.max(buffer.startMs,buffer.endMs-1000):absolute;
        TimeshiftNavigation.Request request=timeshiftNavigation.request(desired,!pause);
        if(pause)playback.setPaused(true);
        requestTimeshift(request,buffer);
    }
    private void requestTimeshift(TimeshiftNavigation.Request request,TimeshiftService.Status buffer){
        long desired=request.positionMs;
        long keepFrom=Math.max(buffer.startMs,desired-(buffer.phase==TimeshiftService.Phase.FULL?1000:30000));
        timeshift.snapshot(timeshiftToken,keepFrom,range->{
            if(!started||playback==null||!timeshiftNavigation.current(request)){timeshift.release(range);return;}
            if(range==null){
                timeshiftNavigation.failed(request);
                if(timeshiftNavigation.waiting())onPlaybackState(playback.state(),0);
                if(!request.boundary)guideToast(R.string.timeshift_wait);return;
            }
            TimeshiftNavigation.Decision decision=timeshiftNavigation.accept(request,range.startMs,range.startMs+range.durationMs);
            if(!decision.accepted){timeshift.release(range);return;}
            TimeshiftPlayback old=timeshiftPlayback;timeshiftPlayback=range;playback.suspend();
            if(decision.startPlayer)playback.playTimeshift(range,decision.positionMs,decision.play,liveParentalTarget());
            else{playback.holdTimeshift(range,decision.positionMs,liveParentalTarget());onPlaybackState(playback.state(),0);}
            timeshift.release(old);if(decision.expired)guideToast(R.string.timeshift_expired);
            if(!timeshiftDragging)timeshiftTimeline.setProgress((int)(decision.positionMs*10000/Math.max(1,range.durationMs)));
            updateTimeshiftUi();if(!request.boundary)showOsd(false);
        });
    }
    private void refreshTimeshiftRange(){
        if(playback==null)return;
        if(timeshiftPlayback==null){enterTimeshift(-1,false);return;}
        TimeshiftService.Status buffer=timeshift.status();
        if(buffer.token!=timeshiftToken||!buffer.available()){guideToast(R.string.timeshift_wait);return;}
        requestTimeshift(timeshiftNavigation.refresh(playback.positionMs()),buffer);
    }
    private void togglePlaybackPause(){
        if(playback==null)return;
        if(playback.state()==PlaybackController.State.ERROR||playback.state()==PlaybackController.State.LOCKED){timeshiftNavigation.setPaused(false);playback.retry();return;}
        pausePlayback(timeshiftNavigation.local()||timeshiftNavigation.pending()?timeshiftNavigation.wantsPlayback():playback.wantsPlayback());
    }
    private void pausePlayback(boolean pause){
        if(playback==null)return;
        if(timeshiftNavigation.pending()){
            timeshiftNavigation.setPaused(pause);
            // Do not turn ENDED into PAUSED or restart the old finite range while a replacement is pending.
            if(!timeshiftNavigation.waiting()&&playback.state()!=PlaybackController.State.ENDED)playback.setPaused(pause);return;
        }
        if(timeshiftPlayback==null){
            if(pause&&timeshiftSettings.enabled())enterTimeshift(-1,true);else playback.setPaused(pause);
        }else{
            timeshiftNavigation.setPaused(pause);
            if(playback.state()==PlaybackController.State.ENDED)timeshiftNavigation.ended();
            if(!timeshiftNavigation.waiting())playback.setPaused(pause);
            onPlaybackState(playback.state(),0);
        }
    }
    private void seekTimeshift(long delta){
        if(playback==null||!timeshiftSettings.enabled())return;
        if(timeshiftNavigation.pending()){enterTimeshift(Math.max(0,timeshiftNavigation.requestedPosition()+delta),!timeshiftNavigation.wantsPlayback());return;}
        if(timeshiftPlayback==null){enterTimeshift(Math.max(0,timeshift.status().endMs+Math.min(-1000,delta)),false);return;}
        long next=timeshiftNavigation.relativePosition(playback.positionMs())+delta;
        TimeshiftService.Status buffer=timeshift.status();
        boolean current=buffer.token==timeshiftToken&&buffer.available();
        long from=current?buffer.startMs:timeshiftPlayback.startMs,until=current?buffer.endMs:timeshiftPlayback.startMs+timeshiftPlayback.durationMs;
        if(timeshiftNavigation.needsRange(next,from,until))
            enterTimeshift(Math.max(from,timeshiftPlayback.startMs+next),!timeshiftNavigation.wantsPlayback());
        else playback.seekTo(next);
        updateTimeshiftUi();
    }
    private void seekTimeshiftProgress(int progress){
        if(timeshiftPlayback!=null&&playback!=null){
            long position=timeshiftPlayback.durationMs*progress/10000;
            if(timeshiftNavigation.waiting()||timeshiftNavigation.pending())enterTimeshift(timeshiftPlayback.startMs+position,!timeshiftNavigation.wantsPlayback());
            else playback.seekTo(position);
        }
    }
    private String timeshiftTime(long ms){long seconds=Math.max(0,ms)/1000;return String.format(java.util.Locale.getDefault(),"%d:%02d",seconds/60,seconds%60);}
    private void updateTimeshiftUi(){
        if(timeshiftPanel==null||timeshiftSettings==null)return;
        updateOsdProgramme();
        timeshiftPanel.setVisibility(timeshiftSettings.enabled()?View.VISIBLE:View.GONE);
        TimeshiftService.Status buffer=timeshift.status();
        int label=buffer.phase==TimeshiftService.Phase.ERROR?R.string.timeshift_error:buffer.phase==TimeshiftService.Phase.RETRYING?R.string.timeshift_retrying:buffer.phase==TimeshiftService.Phase.FULL?R.string.timeshift_full:buffer.available()?R.string.timeshift_recording:R.string.timeshift_wait;
        String text=getString(label)+" · "+timeshiftTime(buffer.endMs-buffer.startMs);
        boolean local=timeshiftPlayback!=null&&playback!=null;
        if(local){long position=timeshiftNavigation.relativePosition(playback.positionMs());text+=" · "+getString(R.string.timeshift_range,timeshiftTime(position),timeshiftTime(timeshiftPlayback.durationMs));
            if(!timeshiftDragging&&!timeshiftTimeline.hasFocus())timeshiftTimeline.setProgress((int)Math.min(10000,position*10000/Math.max(1,timeshiftPlayback.durationMs)));
        }
        timeshiftTimeline.setEnabled(local&&(timeshiftNavigation.waiting()||playback.seekable()));timeshiftText.setText(text);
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
        osdProgramme=label("",17,color(R.color.text_primary));osdProgramme.setMaxLines(2);
        osdProgramme.setEllipsize(android.text.TextUtils.TruncateAt.END);osd.addView(osdProgramme);
        osdActions=new LinearLayout(this);osdActions.setGravity(Gravity.CENTER_VERTICAL);
        osd.addView(osdActions,new LinearLayout.LayoutParams(-1,dp(54)));
        action(R.string.player_previous,OsdPreferences.PREVIOUS,()->zap(-1));
        pauseButton=action(R.string.player_pause,0,this::togglePlaybackPause);
        action(R.string.player_next,OsdPreferences.NEXT,()->zap(1));
        action(R.string.player_audio,OsdPreferences.AUDIO,()->chooseTrack(C.TRACK_TYPE_AUDIO));
        action(R.string.player_subtitles,OsdPreferences.SUBTITLES,()->chooseTrack(C.TRACK_TYPE_TEXT));
        action(R.string.player_settings,0,()->choosePlaybackSettings());
        action(R.string.player_info,OsdPreferences.INFO,()->showPlaybackInfo());
        action(R.string.drawer_channels,0,this::openChannelDrawer);
        action(R.string.player_guide,0,()->setFull(false));
        makeTimeshiftControls();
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
        updateTimeshiftUi();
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
        if(!started||!full||!hasWindowFocus()||osd==null||osd.getVisibility()!=View.VISIBLE||
            (settingsPanel!=null&&settingsPanel.isOpen())||(channelDrawer!=null&&channelDrawer.isOpen()))return;
        if(timeshiftPanel!=null&&timeshiftPanel.hasFocus())return;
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
        reminderLaunch.cancel();
        focusAfterLiveLoss=false;
        stopTimeshift();
        StoredChannel row=channelRows.get(c);
        if(row!=null)selectedRow=row;
        selected=c;title.setText(c.name);
        historyGate.newTune();
        guideGrid.setPlaying(shown.indexOf(c));
        guideSelection++;setProgramme(null);lookupProgramme();
        osdTitle.setText(c.number.isEmpty()?c.name:c.number+"  "+c.name);
        resumeAutoplay=autoplay;
        if(!started||!playbackForeground)return;
        if(playback==null){playback=new PlaybackController(this,playerView,playbackSettings,this::onPlaybackState);}
        refreshController.newSource();
        playSelectedLive(c,autoplay);
        if(full&&(playbackSettings.osdOnTune()||osd.getVisibility()==View.VISIBLE))showOsd(false);
    }
    private void playSelectedLive(Channel c,boolean autoplay){
        final StoredChannel current=selectedRow;
        java.util.concurrent.atomic.AtomicReference<SourceService.PlaybackBinding> resolved=new java.util.concurrent.atomic.AtomicReference<>();
        playback.setLiveStreamListener(stream->{SourceService.PlaybackBinding binding=resolved.get();if(binding!=null&&binding.stream==stream&&selectedRow!=null&&current.sourceId.equals(selectedRow.sourceId)&&current.key.equals(selectedRow.key)){selectedRow=binding.row;channelRows.put(selected,binding.row);}captureLiveStream(stream);});
        playback.play(c,autoplay,current==null?null:current.sourceId+":"+current.key,
            current==null?null:()->{SourceService.PlaybackBinding binding=sources.resolvePlayback(current.sourceId,current.key);resolved.set(binding);return binding.stream;},liveParentalTarget());
    }
    private void onPlaybackState(PlaybackController.State state,int attempt){
        if(timeshiftPlayback!=null&&state==PlaybackController.State.ENDED)timeshiftNavigation.ended();
        int res;
        switch(state){
            case CONNECTING:res=R.string.player_connecting;break;
            case BUFFERING:res=R.string.player_buffering;break;
            case PLAYING:res=timeshiftPlayback==null?R.string.player_live:R.string.timeshift_playing;break;
            case ENDED:res=timeshiftPlayback==null?R.string.player_idle:R.string.timeshift_wait;break;
            case PAUSED:res=R.string.player_paused;break;
            case RETRYING:res=R.string.player_reconnecting;break;
            case ERROR:res=R.string.player_error;break;
            case LOCKED:res=R.string.pc_locked;break;
            default:res=R.string.player_idle;
        }
        String text=getString(res);
        if(state!=PlaybackController.State.LOCKED&&timeshiftPlayback!=null&&timeshiftNavigation.waiting())text=getString(timeshiftNavigation.expired()?R.string.timeshift_expired:timeshiftNavigation.wantsPlayback()?R.string.timeshift_wait:R.string.player_paused);
        // Keep only the last successful Live identity, not a second viewing history.
        if(started&&selectedRow!=null&&timeshiftPlayback==null&&state==PlaybackController.State.PLAYING){
            String identity=ChannelNavigation.identity(selectedRow);
            if(!java.util.Objects.equals(lastLiveIdentity,identity)){
                lastLiveIdentity=identity;liveNavigationPrefs.edit().putString("last_live",identity).apply();
            }
        }
        if(started&&selectedRow!=null&&historyGate.claim(state==PlaybackController.State.PLAYING,history.enabled())){
            history.record(selectedRow.sourceId,selectedRow.key,System.currentTimeMillis(),this::applyHistory);
        }
        if(state==PlaybackController.State.ERROR||state==PlaybackController.State.LOCKED)refreshController.idle();
        if(state==PlaybackController.State.RETRYING)text+=" ("+attempt+"/5)";
        osdState.setText(text);status.setText(text);
        pauseButton.setText(state==PlaybackController.State.ERROR?R.string.player_retry:
            state==PlaybackController.State.PAUSED||state==PlaybackController.State.ENDED||state==PlaybackController.State.LOCKED?R.string.player_play:R.string.player_pause);
        if(timeshiftPlayback!=null&&timeshiftNavigation.waiting())pauseButton.setText(timeshiftNavigation.wantsPlayback()?R.string.player_pause:R.string.player_play);
        boolean busy=state==PlaybackController.State.CONNECTING||state==PlaybackController.State.BUFFERING||
            state==PlaybackController.State.RETRYING||state==PlaybackController.State.ERROR||state==PlaybackController.State.LOCKED;
        busy|=timeshiftPlayback!=null&&timeshiftNavigation.waiting();
        videoMessage.setText(text);videoMessage.setVisibility(busy?View.VISIBLE:View.GONE);
    }
    private void showOsd(boolean focus){
        if(!full||(channelDrawer!=null&&channelDrawer.isOpen()))return;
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
    private void openChannelDrawer(){
        if(!full||channelDrawer.isOpen()||settingsPanel.isOpen())return;
        hideOsd();channelDrawer.open();
    }
    private void playDrawerChannel(StoredChannel row){
        Channel display=displays.get(ChannelNavigation.identity(row));
        if(display==null)return;
        if(display!=selected||playback==null||playback.state()==PlaybackController.State.ERROR)tune(display);
        else if(playbackSettings.osdOnTune())showOsd(false);
        if(navigation.browsingGroup().equals(navigation.playbackGroup()))guideGrid.focusRow(navigation.playingIndex());
    }
    private void zap(int direction){
        StoredChannel next=navigation.adjacent(direction);
        if(next==null)return;
        Channel display=displays.get(ChannelNavigation.identity(next));
        if(display==null)return;
        if(display==selected&&playback!=null&&playback.state()!=PlaybackController.State.ERROR)return;
        navigation.zapped(next);tune(display);
        if(navigation.browsingGroup().equals(navigation.playbackGroup()))guideGrid.focusRow(navigation.playingIndex());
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
    private SettingsPanel.Row setting(int title,String detail,Runnable action){
        return new SettingsPanel.Row(getString(title),detail,action);
    }
    private void settingsPage(int title,Supplier<List<SettingsPanel.Row>> rows){
        if(settingsPanel.isOpen())settingsPanel.push(getString(title),rows);else settingsPanel.open(getString(title),rows);
    }
    private void openSettings(){
        settingsPanel.open(getString(R.string.settings_title),()->Arrays.asList(
            setting(R.string.settings_general,null,this::chooseGeneralSettings),
            setting(R.string.settings_playlists,null,this::choosePlaylistSettings),
            setting(R.string.epg_title,null,this::chooseEpgSettings),
            setting(R.string.settings_appearance,null,this::chooseAppearanceSettings),
            setting(R.string.settings_playback,null,this::choosePlaybackSettings),
            setting(R.string.settings_remote,null,this::chooseRemoteSettings),
            setting(R.string.archive_title,null,this::chooseArchiveSettings),
            setting(R.string.timeshift_title,null,this::chooseTimeshiftSettings),
            setting(R.string.dvr_title,null,this::chooseDvrSettings),
            setting(R.string.mv_title,null,this::chooseMultiviewSettings),
            setting(R.string.rm_title,null,this::chooseReminderSettings),
            setting(R.string.settings_parental,null,this::chooseParentalSettings),
            setting(R.string.settings_other,null,()->settingsPage(R.string.settings_other,()->Arrays.asList(setting(R.string.bk_title,null,()->openScreenForResult(new Intent(this,app.lunatv.player.ui.BackupActivity.class),206))))),
            setting(R.string.settings_about,null,this::chooseAbout)));
    }
    private void chooseArchiveSettings(){
        app.lunatv.player.data.CatchupSettings settings=AppServices.get(this).catchupSettings;
        settingsPage(R.string.archive_title,()->Arrays.asList(
            setting(R.string.archive_enabled,onOff(settings.enabled()),()->choices(R.string.archive_enabled,new String[]{getString(R.string.player_afr_off),getString(R.string.player_afr_on)},settings.enabled()?1:0,which->settings.setEnabled(which==1))),
            setting(R.string.archive_resume,onOff(settings.resume()),()->choices(R.string.archive_resume,new String[]{getString(R.string.player_afr_off),getString(R.string.player_afr_on)},settings.resume()?1:0,which->settings.setResume(which==1)))));
    }
    private void chooseTimeshiftSettings(){
        int[] windows={5,15,30,60},quotas={128,256,512,1024};
        settingsPage(R.string.timeshift_title,()->Arrays.asList(
            setting(R.string.timeshift_enabled,onOff(timeshiftSettings.enabled()),()->choices(R.string.timeshift_enabled,new String[]{getString(R.string.player_afr_off),getString(R.string.player_afr_on)},timeshiftSettings.enabled()?1:0,which->{if(timeshiftSettings.enabled()!=(which==1))changeTimeshiftSettings(()->timeshiftSettings.setEnabled(which==1));})),
            setting(R.string.timeshift_window,getString(R.string.timeshift_minutes,timeshiftSettings.minutes()),()->{
                String[] names=new String[windows.length];int selected=0;for(int i=0;i<windows.length;i++){names[i]=getString(R.string.timeshift_minutes,windows[i]);if(windows[i]==timeshiftSettings.minutes())selected=i;}
                choices(R.string.timeshift_window,names,selected,which->{if(timeshiftSettings.minutes()!=windows[which])changeTimeshiftSettings(()->timeshiftSettings.setMinutes(windows[which]));});
            }),
            setting(R.string.timeshift_quota,timeshiftSettings.megabytes()+" MiB",()->{
                String[] names=new String[quotas.length];int selected=0;for(int i=0;i<quotas.length;i++){names[i]=quotas[i]+" MiB";if(quotas[i]==timeshiftSettings.megabytes())selected=i;}
                choices(R.string.timeshift_quota,names,selected,which->{if(timeshiftSettings.megabytes()!=quotas[which])changeTimeshiftSettings(()->timeshiftSettings.setMegabytes(quotas[which]));});
            }),
            setting(R.string.timeshift_support,getString(R.string.timeshift_help),()->new AlertDialog.Builder(this).setTitle(R.string.timeshift_support).setMessage(R.string.timeshift_help).setPositiveButton(android.R.string.ok,null).show())));
    }
    private void stopForScreen(){
        resumeAutoplay=viewingWantsPlayback();playbackForeground=false;started=false;remotePress.clear();
        stopTimeshift();if(playback!=null){playback.release();playback=null;}
        uiHandler.removeCallbacks(timeshiftTick);updateAfrSession();
    }
    private void openScreen(Intent intent){
        if(!started||!playbackForeground||isFinishing()||isDestroyed())return;stopForScreen();startActivity(intent);
    }
    private void openScreenForResult(Intent intent,int request){
        if(!started||!playbackForeground||isFinishing()||isDestroyed())return;stopForScreen();startActivityForResult(intent,request);
    }
    private void openDvr(){openScreen(app.lunatv.player.ui.DvrActivity.intent(this,selectedRow));}
    private app.lunatv.player.ui.MultiviewSettingsPanel multiviewSettingsUi;
    private AlertDialog multiviewDialog;
    private app.lunatv.player.ui.ReminderSettingsPanel reminderSettingsUi;
    private final app.lunatv.player.playback.ReminderLaunch reminderLaunch=new app.lunatv.player.playback.ReminderLaunch();
    private app.lunatv.player.ui.ParentalSettingsPanel parentalSettingsUi;
    private app.lunatv.player.data.ParentalPolicy.Target liveParentalTarget(){StoredChannel row=channelRows.get(selected);return row==null?null:app.lunatv.player.data.ParentalPolicy.Target.channel(row.sourceId,row.key);}
    private app.lunatv.player.ui.ParentalPolicyUi parentalRulesUi;
    private void editParentalRule(app.lunatv.player.data.ParentalPolicy.Target target,String label){if(parentalRulesUi!=null)parentalRulesUi.close();AppServices services=AppServices.get(this);parentalRulesUi=new app.lunatv.player.ui.ParentalPolicyUi(this,services.parental,services.parentalAccess,settingsPanel::refresh);parentalRulesUi.target(target,label);}
    private void chooseParentalSettings(){if(parentalSettingsUi!=null)parentalSettingsUi.close();AppServices services=AppServices.get(this);parentalSettingsUi=new app.lunatv.player.ui.ParentalSettingsPanel(this,settingsPanel,services.parental,services.parentalAccess);parentalSettingsUi.open();}
    private void chooseReminderSettings(){if(reminderSettingsUi!=null)reminderSettingsUi.close();reminderSettingsUi=new app.lunatv.player.ui.ReminderSettingsPanel(this,settingsPanel,AppServices.get(this).reminderSettings,()->AppServices.get(this).reminderScheduler.refresh(),()->openScreen(app.lunatv.player.ui.RemindersActivity.intent(this,null,null)));reminderSettingsUi.open();}
    private void readReminderIntent(Intent intent){if(intent!=null&&intent.getBooleanExtra("reminder_live",false)){reminderLaunch.request(intent.getStringExtra("source"),intent.getStringExtra("channel_key"));intent.removeExtra("reminder_live");}}
    private boolean openExternalLive(String sourceId,String channelKey){
        StoredChannel row=navigation.selectExternal(sourceId,channelKey);
        if(row==null)return false;
        Channel display=displays.get(ChannelNavigation.identity(row));
        if(display==null)return false;
        tune(display);setFull(true);return true;
    }
    private void applyReminderLive(boolean loaded){if(!started)return;app.lunatv.player.playback.ReminderLaunch.Target target=reminderLaunch.ready();if(target==null)return;if(openExternalLive(target.source,target.key))return;if(loaded){reminderLaunch.cancel();guideToast(R.string.load_failed);}}
    private void requestReminderCatalogue(){long ticket=reminderLaunch.beginRead();io.execute(()->{try{List<StoredChannel> channels=sources.navigationChannels();List<StoredSource> registry=sources.sources();runOnUiThread(()->{if(!isDestroyed()&&reminderLaunch.loaded(ticket)){sourceRegistry=registry;registryLoaded=true;showChannels(channels);}});}catch(RuntimeException unavailable){runOnUiThread(()->{if(!isDestroyed()&&reminderLaunch.failed(ticket))guideToast(R.string.load_failed);});}});}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);readReminderIntent(intent);if(reminderLaunch.pending())requestReminderCatalogue();}
    @Override protected void onSaveInstanceState(Bundle state){saveBrowsing();app.lunatv.player.playback.ReminderLaunch.Target target=reminderLaunch.saved();if(target!=null){state.putString("reminder_source",target.source);state.putString("reminder_key",target.key);}super.onSaveInstanceState(state);}
    private void chooseMultiviewSettings(){if(multiviewSettingsUi!=null)multiviewSettingsUi.close();multiviewSettingsUi=new app.lunatv.player.ui.MultiviewSettingsPanel(this,settingsPanel,AppServices.get(this).multiviewSettings,()->{},this::openMultiview);multiviewSettingsUi.open();}
    private void openMultiview(){
        if(!AppServices.get(this).multiviewSettings.enabled()){guideToast(R.string.mv_enable_needed);return;}
        multiviewDialog=new AlertDialog.Builder(this).setTitle(R.string.mv_title).setMessage(R.string.mv_launch_confirm).setPositiveButton(android.R.string.ok,(d,w)->{if(!started)return;
            openScreenForResult(app.lunatv.player.ui.MultiviewActivity.intent(this,selectedRow),205);
        }).setNegativeButton(android.R.string.cancel,null).create();multiviewDialog.show();
    }
    private void chooseDvrSettings(){if(dvrSettingsUi!=null)dvrSettingsUi.close();dvrSettingsUi=new app.lunatv.player.ui.DvrSettingsPanel(this,settingsPanel,AppServices.get(this).dvrSettings,()->{},this::openDvr);dvrSettingsUi.open();}
    private boolean viewingWantsPlayback(){return playback==null?resumeAutoplay:timeshiftNavigation.local()||timeshiftNavigation.pending()?timeshiftNavigation.wantsPlayback():playback.wantsPlayback();}
    private void applyTimeshiftSettings(){if(selected!=null)tune(selected,viewingWantsPlayback());else stopTimeshift();updateTimeshiftUi();}
    private void dismissTimeshiftSettingsDialog(){
        AlertDialog old=timeshiftSettingsDialog;timeshiftSettingsDialog=null;
        if(old!=null)old.dismiss();
    }
    private void changeTimeshiftSettings(Runnable change){
        if(!started||isFinishing()||isDestroyed())return;
        dismissTimeshiftSettingsDialog();
        Runnable apply=()->{change.run();applyTimeshiftSettings();if(settingsPanel!=null)settingsPanel.refresh();};
        if(selected==null||playback==null){apply.run();return;}
        timeshiftSettingsDialog=new AlertDialog.Builder(this).setTitle(R.string.timeshift_title).setMessage(R.string.timeshift_reset_confirm)
            .setPositiveButton(android.R.string.ok,(dialog,which)->{
                if(!started||isFinishing()||isDestroyed()||dialog!=timeshiftSettingsDialog||!timeshiftSettingsDialog.isShowing())return;
                dismissTimeshiftSettingsDialog();apply.run();
            }).setNegativeButton(android.R.string.cancel,null).create();
        timeshiftSettingsDialog.setOnDismissListener(dialog->{if(dialog==timeshiftSettingsDialog)timeshiftSettingsDialog=null;});timeshiftSettingsDialog.show();
    }
    private int remoteKeyLabel(RemoteBinding.Key key){
        switch(key){
            case UP:return R.string.remote_up;
            case DOWN:return R.string.remote_down;
            case LEFT:return R.string.remote_left;
            case RIGHT:return R.string.remote_right;
            case OK:return R.string.remote_ok;
            case CHANNEL_UP:return R.string.remote_channel_up;
            case CHANNEL_DOWN:return R.string.remote_channel_down;
            default:return R.string.remote_info;
        }
    }
    private int remoteActionLabel(RemoteBinding.Action action){
        switch(action){
            case NEXT:return R.string.remote_next;
            case PREVIOUS:return R.string.remote_previous;
            case CHANNELS:return R.string.drawer_channels;
            case OSD:return R.string.remote_osd;
            case GUIDE:return R.string.player_guide;
            case SETTINGS:return R.string.settings_title;
            case INFO:return R.string.player_info;
            case PAUSE:return R.string.remote_pause;
            default:return R.string.remote_none;
        }
    }
    private void chooseRemoteSettings(){
        settingsPage(R.string.settings_remote,()->{
            List<SettingsPanel.Row> rows=new ArrayList<>();
            for(RemoteBinding.Key key:RemoteBinding.Key.values()){
                rows.add(setting(remoteKeyLabel(key),getString(remoteActionLabel(remote.action(key))),()->chooseRemoteAction(key)));
            }
            rows.add(setting(R.string.remote_reset,null,()->new AlertDialog.Builder(this)
                .setTitle(R.string.remote_reset).setMessage(R.string.remote_reset_confirm)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w)->{remote.reset();settingsPanel.refresh();}).show()));
            return rows;
        });
    }
    private void chooseRemoteAction(RemoteBinding.Key key){
        RemoteBinding.Action[] actions=RemoteBinding.Action.values();
        String[] names=new String[actions.length];
        for(int i=0;i<actions.length;i++)names[i]=getString(remoteActionLabel(actions[i]));
        choices(remoteKeyLabel(key),names,remote.action(key).ordinal(),which->remote.setAction(key,actions[which]));
    }
    private void chooseGeneralSettings(){
        settingsPage(R.string.settings_general,()->Arrays.asList(
            setting(R.string.history_record,onOff(history.enabled()),()->choices(R.string.history_record,
                new String[]{onOff(false),onOff(true)},history.enabled()?1:0,which->history.setEnabled(which==1))),
            setting(R.string.history_clear,null,()->new AlertDialog.Builder(this)
                .setTitle(R.string.history_clear).setMessage(R.string.history_clear_confirm)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w)->history.clear(entries->{
                    if(isDestroyed())return;
                    if(entries==null)guideToast(R.string.history_error);else applyHistory(entries);
                })).show())));
    }
    private void applyHistory(List<HistoryEntry> entries){
        if(entries==null||isDestroyed()||!started)return;
        navigation.setHistory(entries);rebuildGroupList();
        if(ChannelNavigation.HISTORY.equals(navigation.browsingGroup()))renderGroup(true);
        if(channelDrawer.isOpen())channelDrawer.refresh();
    }
    private void plannedSection(int title){
        settingsPage(title,()->Arrays.asList(setting(R.string.settings_planned,getString(R.string.settings_not_ready),settingsPanel::back)));
    }
    private void choosePlaylistSettings(){
        settingsPage(R.string.settings_playlists,()->Arrays.asList(
            setting(R.string.source_add,null,()->{if(load.isEnabled())chooseSource();else guideToast(R.string.loading);}),
            setting(R.string.source_refresh,null,()->{if(refreshSources.isEnabled())refreshSources();else guideToast(R.string.loading);}),
            setting(R.string.settings_manage_sources,registryLoaded?Integer.toString(sourceRegistry.size()):getString(R.string.loading),this::managePlaylists)));
    }
    private String sourceType(IptvSource.Type type){
        switch(type){case XTREAM:return "Xtream Codes";case STALKER:return "Stalker Portal";case VPORTAL:return "VPortal";default:return "M3U / M3U8";}
    }
    private String sourceName(StoredSource source){return source.name.trim().isEmpty()?sourceType(source.type):source.name;}
    private StoredSource registeredSource(String id){
        for(StoredSource s:sourceRegistry)if(s.id.equals(id))return s;return null;
    }
    private void managePlaylists(){
        settingsPage(R.string.settings_manage_sources,()->{
            List<SettingsPanel.Row> rows=new ArrayList<>();
            for(StoredSource s:sourceRegistry){
                String detail=sourceType(s.type)+" · "+onOff(s.enabled);
                rows.add(new SettingsPanel.Row(sourceName(s),detail,()->playlistDetails(s.id)));
            }
            if(rows.isEmpty())rows.add(setting(registryLoaded?R.string.source_add:R.string.loading,null,()->{
                if(registryLoaded&&load.isEnabled())chooseSource();
            }));
            return rows;
        });
    }
    private void playlistDetails(String id){
        settingsPage(R.string.settings_manage_sources,()->{
            StoredSource s=registeredSource(id);
            if(s==null)return Arrays.asList(setting(R.string.source_missing,null,settingsPanel::back));
            String last=s.updatedAt<=0?getString(R.string.player_unknown):java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(s.updatedAt));
            return Arrays.asList(
                new SettingsPanel.Row(sourceName(s),sourceType(s.type),()->renamePlaylist(s)),
                setting(R.string.settings_parental,null,()->editParentalRule(app.lunatv.player.data.ParentalPolicy.Target.source(id),s.name)),
                setting(R.string.source_enabled,onOff(s.enabled),()->sourceJob(()->{sources.setEnabled(id,!s.enabled);return false;},null)),
                setting(R.string.source_edit,null,()->editPlaylist(s)),
                setting(R.string.channel_manage,null,()->openChannelEditor(s.id)),
                setting(R.string.source_refresh_one,last,()->{
                    if(!s.enabled){guideToast(R.string.source_disabled);return;}
                    sourceJob(()->sources.refresh(id),null);
                }),
                setting(R.string.source_delete,null,()->deletePlaylist(s)));
        });
    }
    private void openChannelEditor(String source){
        if(!sourceActionReady())return;
        Object page=settingsPanel.pageToken();sourceEditLoading=true;
        io.execute(()->{
            List<StoredChannel> rows=null;
            try{rows=sources.editableChannels(source);}catch(RuntimeException ignored){}
            final List<StoredChannel> result=rows;
            runOnUiThread(()->{
                sourceEditLoading=false;
                if(isDestroyed()||!started||!settingsPanel.isCurrent(page))return;
                if(result==null){guideToast(R.string.load_failed);return;}
                editorSource=source;editorRows=result;editorQuery="";editorHiddenOnly=false;
                channelEditorPage(0);
            });
        });
    }
    private List<StoredChannel> filteredEditorRows(){
        List<StoredChannel> filtered=new ArrayList<>();String needle=editorQuery.toLowerCase(java.util.Locale.ROOT);
        for(StoredChannel row:editorRows){
            if(editorHiddenOnly&&!row.preferences.hidden)continue;
            Channel c=row.displayChannel();
            if(c.name.toLowerCase(java.util.Locale.ROOT).contains(needle)||c.number.toLowerCase(java.util.Locale.ROOT).contains(needle))filtered.add(row);
        }
        return filtered;
    }
    private void channelEditorPage(int offset){
        settingsPage(R.string.channel_manage,()->{
            List<StoredChannel> filtered=filteredEditorRows();
            int start=Math.min(offset,Math.max(0,((filtered.size()-1)/50)*50));
            List<SettingsPanel.Row> rows=new ArrayList<>();
            rows.add(setting(R.string.channels_search,editorQuery,()->{
                LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
                EditText query=field(form,R.string.channels_search_hint,false,false);query.setText(editorQuery);
                query.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
                new AlertDialog.Builder(this).setTitle(R.string.channels_search).setView(form)
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(android.R.string.ok,(d,w)->{
                        editorQuery=query.getText().toString().trim();settingsPanel.back();channelEditorPage(0);
                    }).show();
            }));
            rows.add(setting(R.string.channel_hidden_only,onOff(editorHiddenOnly),()->{
                editorHiddenOnly=!editorHiddenOnly;settingsPanel.back();channelEditorPage(0);
            }));
            rows.add(setting(R.string.channel_reset_order,null,()->new AlertDialog.Builder(this)
                .setTitle(R.string.channel_reset_order).setMessage(R.string.channel_reset_order_confirm)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w)->editorJob(()->sources.resetChannelOrder(editorSource))).show()));
            if(start>0)rows.add(setting(R.string.player_previous,null,()->{settingsPanel.back();channelEditorPage(start-50);}));
            for(int i=start;i<Math.min(start+50,filtered.size());i++){
                StoredChannel row=filtered.get(i);Channel c=row.displayChannel();
                String detail=(row.preferences.hidden?getString(R.string.channel_hidden)+" · ":"")+
                    (c.group.isEmpty()?getString(R.string.group_ungrouped):c.group);
                rows.add(new SettingsPanel.Row(c.name,detail,()->channelEditDetails(row.key)));
            }
            if(start+50<filtered.size())rows.add(setting(R.string.player_next,null,()->{settingsPanel.back();channelEditorPage(start+50);}));
            if(filtered.isEmpty())rows.add(setting(R.string.no_channels,null,()->{}));
            return rows;
        });
    }
    private StoredChannel editableRow(String key){
        for(StoredChannel row:editorRows)if(row.key.equals(key))return row;return null;
    }
    private void channelEditDetails(String key){
        settingsPage(R.string.channel_manage,()->{
            StoredChannel row=editableRow(key);
            if(row==null)return Arrays.asList(setting(R.string.source_missing,null,settingsPanel::back));
            Channel c=row.displayChannel();
            return Arrays.asList(
                new SettingsPanel.Row(c.name,c.number,()->editChannelText(row,false)),
                setting(R.string.channel_rename,c.name,()->editChannelText(row,false)),
                setting(R.string.channel_group,c.group.isEmpty()?getString(R.string.group_ungrouped):c.group,()->editChannelText(row,true)),
                setting(R.string.channel_hidden,onOff(row.preferences.hidden),()->editorJob(()->sources.hideChannel(row.sourceId,row.key,!row.preferences.hidden))),
                setting(R.string.settings_parental,null,()->editParentalRule(app.lunatv.player.data.ParentalPolicy.Target.channel(row.sourceId,row.key),c.name)),
                setting(R.string.channel_move_up,null,()->editorJob(()->sources.moveChannel(row.sourceId,row.key,-1))),
                setting(R.string.channel_move_down,null,()->editorJob(()->sources.moveChannel(row.sourceId,row.key,1))));
        });
    }
    private void editChannelText(StoredChannel row,boolean group){
        editChannelText(row,group,value->saveChannelText(row,group,value));
    }
    private void editChannelText(StoredChannel row,boolean group,java.util.function.Consumer<String> save){
        if(!sourceActionReady())return;
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
        int heading=group?R.string.channel_group:R.string.channel_rename;
        EditText input=field(form,heading,false,false);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
        input.setText(group?row.displayChannel().group:row.displayChannel().name);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(heading).setView(form)
            .setNegativeButton(android.R.string.cancel,null)
            .setNeutralButton(R.string.channel_provider_value,(d,w)->save.accept(null))
            .setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            String value=input.getText().toString().trim();
            if(!group&&value.isEmpty()){input.setError(getString(R.string.channel_rename));return;}
            if(!sourceActionReady())return;
            dialog.dismiss();save.accept(value);
        }));dialog.show();
    }
    private void saveChannelText(StoredChannel row,boolean group,String value){
        editorJob(()->{
            if(group)sources.groupChannel(row.sourceId,row.key,value);
            else sources.renameChannel(row.sourceId,row.key,value);
        });
    }
    private void editorJob(Runnable operation){
        if(!sourceActionReady())return;
        final String source=editorSource;
        load.setEnabled(false);refreshSources.setEnabled(false);
        io.execute(()->{
            try{
                operation.run();List<StoredChannel> edited=sources.editableChannels(source);
                List<StoredChannel> active=sources.navigationChannels();List<StoredSource> registry=sources.sources();
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    load.setEnabled(true);refreshSources.setEnabled(true);
                    if(source.equals(editorSource))editorRows=edited;
                    sourceRegistry=registry;registryLoaded=true;showChannels(active);
                    settingsPanel.refresh();
                });
            }catch(RuntimeException e){
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    load.setEnabled(true);refreshSources.setEnabled(true);guideToast(R.string.load_failed);
                });
            }
        });
    }
    private void renamePlaylist(StoredSource s){
        if(!sourceActionReady())return;
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
        EditText name=field(form,R.string.source_name,false,false);name.setText(sourceName(s));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.source_rename).setView(form)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            String value=name.getText().toString().trim();
            if(value.isEmpty()){name.setError(getString(R.string.source_name));return;}
            dialog.dismiss();sourceJob(()->{sources.rename(s.id,value);return false;},null);
        }));
        dialog.show();
    }
    private boolean sourceActionReady(){
        if(!load.isEnabled()||sourceEditLoading){guideToast(R.string.loading);return false;}
        return true;
    }
    private void sourceJob(CatalogueJob job,String retuneId){
        if(sourceActionReady()){if(parentalRulesUi!=null)parentalRulesUi.close();AppServices services=AppServices.get(this);parentalRulesUi=new app.lunatv.player.ui.ParentalPolicyUi(this,services.parental,services.parentalAccess,()->{});parentalRulesUi.authorize(()->{if(started&&sourceActionReady())catalogueJob(job,retuneId);});}
    }
    private void deletePlaylist(StoredSource s){
        if(!sourceActionReady())return;
        new AlertDialog.Builder(this).setTitle(R.string.source_delete)
            .setMessage(getString(R.string.source_delete_confirm,sourceName(s)))
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.source_delete,(d,w)->
                sourceJob(()->{sources.delete(s.id);return false;},null)).show();
    }
    private void editPlaylist(StoredSource source){
        if(!sourceActionReady())return;
        Object page=settingsPanel.pageToken();sourceEditLoading=true;
        io.execute(()->{
            SourceConfiguration config=null;boolean success=false;
            try{config=sources.configuration(source.id);success=true;}catch(RuntimeException ignored){}
            final SourceConfiguration old=config;final boolean ready=success;
            runOnUiThread(()->{
                sourceEditLoading=false;
                if(isDestroyed()||!started||!settingsPanel.isCurrent(page))return;
                if(!ready){guideToast(R.string.load_failed);return;}
                sourceDialog(source.type,source,old);
            });
        });
    }
    private String[] densityNames(){
        return new String[]{getString(R.string.guide_density_compact),getString(R.string.guide_density_normal),getString(R.string.guide_density_large)};
    }
    private void applyAppearance(){
        GuideDensity density=appearance.density();
        guideGrid.setDensity(density);guideGrid.setLogosEnabled(appearance.logos());guideGrid.setLogosActive(started&&!full);
        focusedProgramme.setDensity(density);
        focusedProgramme.setArtworkEnabled(appearance.artwork());
        focusedProgramme.setArtworkActive(started&&!full);
        channelDrawer.applyAppearance(density,appearance.artwork(),appearance.logos());
    }
    private void chooseLanguage(){
        String[] names={getString(R.string.language_system),"Русский","Deutsch","English"};
        choices(R.string.app_language,names,appearance.language().ordinal(),which->{
            AppLanguage language=AppLanguage.values()[which];
            if(language==appearance.language())return;
            new AlertDialog.Builder(this).setTitle(R.string.app_language)
                .setMessage(R.string.language_restart)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w)->{
                    appearance.setLanguage(language);
                    recreate();
                }).show();
        });
    }
    private void chooseAppearanceSettings(){
        settingsPage(R.string.settings_appearance,()->Arrays.asList(
            setting(R.string.settings_theme,getString(R.string.settings_graphite),()->{}),
            setting(R.string.app_language,appearance.language()==AppLanguage.SYSTEM?getString(R.string.language_system):new String[]{"","Русский","Deutsch","English"}[appearance.language().ordinal()],this::chooseLanguage),
            setting(R.string.guide_density,densityNames()[appearance.density().ordinal()],()->choices(R.string.guide_density,densityNames(),appearance.density().ordinal(),which->{
                appearance.setDensity(GuideDensity.values()[which]);applyAppearance();
            })),
            setting(R.string.guide_artwork,onOff(appearance.artwork()),()->choices(R.string.guide_artwork,new String[]{onOff(false),onOff(true)},appearance.artwork()?1:0,which->{
                appearance.setArtwork(which==1);applyAppearance();
            })),
            setting(R.string.channel_logos,onOff(appearance.logos()),()->choices(R.string.channel_logos,new String[]{onOff(false),onOff(true)},appearance.logos()?1:0,which->{appearance.setLogos(which==1);applyAppearance();})),
            setting(R.string.player_osd_settings,null,this::chooseOsdSettings)));
    }
    private void chooseAbout(){
        String version;
        try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException ex){version=getString(R.string.player_unknown);}
        final String value=version;
        settingsPage(R.string.settings_about,()->Arrays.asList(
            setting(R.string.app_name,value,settingsPanel::back),
            setting(R.string.settings_platform,"Android TV · Java · Media3",settingsPanel::back)));
    }
    private String onOff(boolean on){return getString(on?R.string.player_afr_on:R.string.player_afr_off);}
    private void choices(int title,String[] names,int selected,IntConsumer change){
        settingsPanel.push(getString(title),()->{
            List<SettingsPanel.Row> rows=new ArrayList<>();
            for(int i=0;i<names.length;i++){
                final int choice=i;
                rows.add(new SettingsPanel.Row(names[i],i==selected?getString(R.string.settings_selected):null,()->{
                    change.accept(choice);settingsPanel.back();
                }));
            }
            return rows;
        },selected);
    }
    private void choosePlaybackSettings(){
        settingsPage(R.string.settings_playback,()->Arrays.asList(
            setting(R.string.player_buffer,getString(bufferLabel(playbackSettings.bufferProfile())),this::chooseBuffer),
            setting(R.string.player_picture,pictureNames()[playbackSettings.pictureMode().ordinal()],this::choosePicture),
            setting(R.string.player_afr,onOff(playbackSettings.afrEnabled()),this::chooseAfr),
            setting(R.string.player_audio_output,getString(audioModeLabel(playbackSettings.audioOutput())),this::chooseAudioOutput),
            setting(R.string.player_preferred_audio,getString(languageLabel(playbackSettings.audioLanguage())),()->choosePreferredLanguage(false)),
            setting(R.string.player_preferred_subtitles,getString(languageLabel(playbackSettings.subtitleLanguage())),()->choosePreferredLanguage(true)),
            setting(R.string.vod_quality,qualityNames()[playbackSettings.vodQuality().ordinal()],this::chooseVodQuality),
            setting(R.string.player_osd_settings,null,this::chooseOsdSettings),
            setting(R.string.player_info,playback==null?getString(R.string.settings_no_stream):null,()->{
                if(playback!=null)showPlaybackInfo();else guideToast(R.string.settings_no_stream);
            })));
    }
    private String[] qualityNames(){return new String[]{getString(R.string.vod_quality_auto),getString(R.string.vod_quality_low),getString(R.string.vod_quality_high)};}
    private void chooseVodQuality(){choices(R.string.vod_quality,qualityNames(),playbackSettings.vodQuality().ordinal(),which->playbackSettings.setVodQuality(app.lunatv.player.playback.VodQuality.values()[which]));}
    private String timeoutLabel(int seconds){return seconds==0?getString(R.string.player_osd_manual):getString(R.string.player_osd_seconds,seconds);}
    private void chooseOsdSettings(){
        settingsPage(R.string.player_osd_settings,()->Arrays.asList(
            setting(R.string.player_osd_timeout,timeoutLabel(playbackSettings.osdTimeout()),this::chooseOsdTimeout),
            setting(R.string.player_osd_opacity,playbackSettings.osdOpacity()+"%",this::chooseOsdOpacity),
            setting(R.string.player_osd_buttons,null,this::chooseOsdButtons),
            setting(R.string.player_osd_on_tune,onOff(playbackSettings.osdOnTune()),this::chooseOsdOnTune)));
    }
    private void chooseOsdTimeout(){
        final int[] values={3,5,10,15,0};final String[] names=new String[values.length];int checked=0;
        for(int i=0;i<values.length;i++){names[i]=timeoutLabel(values[i]);if(values[i]==playbackSettings.osdTimeout())checked=i;}
        choices(R.string.player_osd_timeout,names,checked,which->{playbackSettings.setOsdTimeout(values[which]);scheduleOsdHide();});
    }
    private void chooseOsdOpacity(){
        final int[] values={60,80,95,100};final String[] names={"60%","80%","95%","100%"};int checked=0;
        for(int i=0;i<values.length;i++)if(values[i]==playbackSettings.osdOpacity())checked=i;
        choices(R.string.player_osd_opacity,names,checked,which->{playbackSettings.setOsdOpacity(values[which]);applyOsdPreferences();});
    }
    private void chooseOsdButtons(){
        final int[] bits={OsdPreferences.PREVIOUS,OsdPreferences.NEXT,OsdPreferences.AUDIO,OsdPreferences.SUBTITLES,OsdPreferences.INFO};
        final int[] labels={R.string.player_previous,R.string.player_next,R.string.player_audio,R.string.player_subtitles,R.string.player_info};
        settingsPage(R.string.player_osd_buttons,()->{
            List<SettingsPanel.Row> rows=new ArrayList<>();
            for(int i=0;i<bits.length;i++){
                final int bit=bits[i];rows.add(setting(labels[i],onOff(OsdPreferences.visible(playbackSettings.osdActions(),bit)),()->{
                    playbackSettings.setOsdActions(playbackSettings.osdActions()^bit);applyOsdPreferences();settingsPanel.refresh();
                }));
            }
            return rows;
        });
    }
    private void chooseOsdOnTune(){
        String[] names={onOff(false),onOff(true)};
        choices(R.string.player_osd_on_tune,names,playbackSettings.osdOnTune()?1:0,which->playbackSettings.setOsdOnTune(which==1));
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
        choices(R.string.player_audio_output,items,playbackSettings.audioOutput().ordinal(),which->{
            AudioOutputMode next=modes[which];playbackSettings.setAudioOutput(next);
            if(playback!=null)playback.setAudioOutput(next);
        });
    }
    private void choosePreferredLanguage(boolean subtitle){
        final TrackLanguage[] modes=subtitle?TrackLanguage.values():new TrackLanguage[]{
            TrackLanguage.AUTO,TrackLanguage.RUSSIAN,TrackLanguage.GERMAN,TrackLanguage.ENGLISH};
        final String[] items=new String[modes.length];int checked=0;
        TrackLanguage selected=subtitle?playbackSettings.subtitleLanguage():playbackSettings.audioLanguage();
        for(int i=0;i<modes.length;i++){items[i]=getString(languageLabel(modes[i]));if(modes[i]==selected)checked=i;}
        choices(subtitle?R.string.player_preferred_subtitles:R.string.player_preferred_audio,items,checked,which->{
            TrackLanguage next=modes[which];
            if(subtitle){playbackSettings.setSubtitleLanguage(next);if(playback!=null)playback.setSubtitleLanguage(next);}
            else{playbackSettings.setAudioLanguage(next);if(playback!=null)playback.setAudioLanguage(next);}
        });
    }
    private void chooseAfr(){
        choices(R.string.player_afr,new String[]{onOff(false),onOff(true)},playbackSettings.afrEnabled()?1:0,which->{
            playbackSettings.setAfrEnabled(which==1);updateAfrSession();
        });
    }
    private void updateAfrSession(){
        uiHandler.removeCallbacks(refreshTick);
        boolean active=started&&playbackForeground&&full&&playbackSettings.afrEnabled();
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
    private String[] pictureNames(){return new String[]{getString(R.string.player_fit),getString(R.string.player_fit_width),
        getString(R.string.player_fit_height),getString(R.string.player_zoom),getString(R.string.player_stretch)};}
    private void choosePicture(){
        final PictureMode[] modes=PictureMode.values();
        choices(R.string.player_picture,pictureNames(),pictureMode.ordinal(),which->{
            pictureMode=modes[which];playbackSettings.setPictureMode(pictureMode);applyPictureMode();
        });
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
        final BufferProfile[] profiles=BufferProfile.values();final String[] names=new String[profiles.length];
        for(int i=0;i<profiles.length;i++)names[i]=getString(bufferLabel(profiles[i]));
        choices(R.string.player_buffer,names,bufferProfile.ordinal(),which->{
            bufferProfile=profiles[which];playbackSettings.setBufferProfile(bufferProfile);
            if(playback!=null)playback.setProfile(bufferProfile);
        });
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
        return remotePress.consume(key);
    }
    private RemoteBinding.Key remappableKey(int key){
        switch(key){
            case KeyEvent.KEYCODE_DPAD_UP:return RemoteBinding.Key.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN:return RemoteBinding.Key.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT:return RemoteBinding.Key.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT:return RemoteBinding.Key.RIGHT;
            case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:return RemoteBinding.Key.OK;
            case KeyEvent.KEYCODE_CHANNEL_UP:return RemoteBinding.Key.CHANNEL_UP;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:return RemoteBinding.Key.CHANNEL_DOWN;
            case KeyEvent.KEYCODE_INFO:return RemoteBinding.Key.INFO;
            default:return null;
        }
    }
    private boolean runRemoteBinding(int key,KeyEvent event){
        RemoteBinding.Key binding=remappableKey(key);
        if(binding==null)return false;
        RemoteBinding.Action action=remote.action(binding);
        if(action==RemoteBinding.Action.NEXT||action==RemoteBinding.Action.PREVIOUS){
            remoteZap(action==RemoteBinding.Action.NEXT?1:-1,event);
        }else{
            remotePress.blockRepeats(key);
            if(event.getRepeatCount()==0){
                switch(action){
                    case CHANNELS:openChannelDrawer();break;
                    case OSD:showOsd(true);break;
                    case GUIDE:setFull(false);break;
                    case SETTINGS:hideOsd();openSettings();break;
                    case INFO:if(playback!=null)showPlaybackInfo();else guideToast(R.string.settings_no_stream);break;
                    case PAUSE:togglePlaybackPause();showOsd(false);break;
                    default:break;
                }
            }
        }
        consume(key);return true;
    }
    private void remoteZap(int direction,KeyEvent event){
        long now=SystemClock.elapsedRealtime();
        // Keep individual clicks immediate; throttle held-key repeats only.
        if(event.getRepeatCount()==0||now-lastZapAt>=250){lastZapAt=now;zap(direction);}
    }
    private RemotePressState.Owner remoteOwner(){
        if(settingsPanel!=null&&settingsPanel.isOpen())return RemotePressState.Owner.SETTINGS;
        if(channelDrawer!=null&&channelDrawer.isOpen())return RemotePressState.Owner.DRAWER;
        if(!full){
            if(focusedProgramme!=null&&focusedProgramme.hasFocus())return RemotePressState.Owner.GUIDE_DETAILS;
            if(groupList!=null&&groupList.hasFocus())return RemotePressState.Owner.GUIDE_GROUPS;
            if(guideGrid!=null&&guideGrid.hasFocus())return RemotePressState.Owner.GUIDE;
            return RemotePressState.Owner.GUIDE_HEADER;
        }
        return osd!=null&&osd.hasFocus()?RemotePressState.Owner.OSD:RemotePressState.Owner.VIDEO;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        int key=event.getKeyCode();
        boolean ok=ChannelOkPress.isOk(key);
        if(event.getAction()==KeyEvent.ACTION_DOWN&&!ok)cancelChannelOk();
        boolean remappable=remappableKey(key)!=null;
        boolean playerShortcut=DrawerKeyPolicy.blocksPlayerShortcut(key);
        boolean tracked=remappable||playerShortcut;
        RemotePressState.Owner owner=tracked?remoteOwner():null;
        if(event.getAction()==KeyEvent.ACTION_UP&&remotePress.release(key,owner))return true;
        if(event.getAction()==KeyEvent.ACTION_DOWN){
            remotePress.beginDown(key,event.getRepeatCount(),owner);
            if(remotePress.suppressDown(key,event.getRepeatCount(),owner,full&&tracked))return consume(key);
        }
        if(settingsPanel!=null&&settingsPanel.isOpen()){
            if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                if(event.getAction()==KeyEvent.ACTION_DOWN){settingsPanel.move(key==KeyEvent.KEYCODE_DPAD_UP?-1:1);return consume(key);}
                return true;
            }
            if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT||playerShortcut){
                if(event.getAction()==KeyEvent.ACTION_DOWN)return consume(key);
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        if(channelDrawer!=null&&channelDrawer.isOpen()){
            if(key==KeyEvent.KEYCODE_MENU&&event.getAction()==KeyEvent.ACTION_DOWN){
                if(event.getRepeatCount()==0){channelDrawer.close();openSettings();}
                remotePress.blockRepeats(key);return consume(key);
            }
            if(channelDrawer.handleKey(key,event)){
                if(event.getAction()==KeyEvent.ACTION_DOWN){
                    // Suppress a held OK/Right after the drawer closes.
                    if(!channelDrawer.isOpen())remotePress.blockRepeats(key);
                    else if(ok)return true; // Channel OK needs the matching release in the drawer.
                    return consume(key);
                }
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        if(key==KeyEvent.KEYCODE_MENU&&event.getAction()==KeyEvent.ACTION_DOWN){
            if(event.getRepeatCount()==0)openSettings();return consume(key);
        }
        if(full&&event.getAction()==KeyEvent.ACTION_DOWN){
            // A held OK/Info assigned to a zap action must use the same throttling as CH +/-.
            if(remotePress.handled(key)&&remappableKey(key)==null)return true;
            if(osd.hasFocus()&&!timeshiftPanel.hasFocus()){
                scheduleOsdHide();
                if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT){
                    moveOsdFocus(key==KeyEvent.KEYCODE_DPAD_LEFT?-1:1);return consume(key);
                }
                if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                    if(key==KeyEvent.KEYCODE_DPAD_DOWN&&timeshiftSettings.enabled()&&event.getRepeatCount()==0)timeshiftBack.requestFocus();
                    if(key==KeyEvent.KEYCODE_DPAD_UP&&event.getRepeatCount()==0)hideOsd();remotePress.blockRepeats(key);return consume(key);
                }
            }
            if(!osd.hasFocus()&&runRemoteBinding(key,event))return true;
            if(key==KeyEvent.KEYCODE_CHANNEL_UP||key==KeyEvent.KEYCODE_CHANNEL_DOWN){
                remoteZap(key==KeyEvent.KEYCODE_CHANNEL_UP?1:-1,event);return consume(key);
            }
            if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY){
                if(playback!=null&&event.getRepeatCount()==0){
                    if(key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)togglePlaybackPause();
                    else pausePlayback(key==KeyEvent.KEYCODE_MEDIA_PAUSE);
                }
                showOsd(false);return consume(key);
            }
            if(key==KeyEvent.KEYCODE_MEDIA_REWIND||key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD){
                if(event.getRepeatCount()==0)seekTimeshift(key==KeyEvent.KEYCODE_MEDIA_REWIND?-30000:30000);
                showOsd(false);return consume(key);
            }
            // The focus may have moved to an OSD button after the first key-down.
            if(remotePress.handled(key))return true;
        }
        return super.dispatchKeyEvent(event);
    }
    private ArrayAdapter<String> rows(List<String> strings) {
        return new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, strings) {
            @Override public View getView(int position, View convert, android.view.ViewGroup parent) {
                TextView text = (TextView) super.getView(position, convert, parent);
                boolean active=position==navigation.groupIndex();
                text.setTextColor(color(active?R.color.accent:R.color.text_primary));
                text.setTypeface(android.graphics.Typeface.DEFAULT,active?android.graphics.Typeface.BOLD:android.graphics.Typeface.NORMAL);
                text.setTextSize(17);
                text.setMinHeight(dp(52));
                text.setSingleLine(true);
                text.setEllipsize(android.text.TextUtils.TruncateAt.END);
                return text;
            }
        };
    }
    private void setProgramme(EpgProgramme p){
        String text="";
        if(p!=null){
            java.text.DateFormat clock=android.text.format.DateFormat.getTimeFormat(this);
            text=clock.format(new java.util.Date(p.startMillis))+" – "+clock.format(new java.util.Date(p.endMillis))+"  "+p.title;
        }
        liveProgrammeText=text;guideProgramme.setText(text);updateOsdProgramme();
    }
    private void updateOsdProgramme(){
        if(osdProgramme==null)return;
        String text=liveProgrammeText;
        if(timeshiftPlayback!=null&&!text.isEmpty())text=getString(R.string.timeshift_live_programme,text);
        osdProgramme.setText(text);osdProgramme.setVisibility(text.isEmpty()?View.GONE:View.VISIBLE);
    }
    private void lookupProgramme(){
        if(!started||selectedRow==null||guideLookupBusy||isDestroyed())return;
        final StoredChannel row=selectedRow;final long ticket=guideSelection;
        guideLookupBusy=true;
        guideReadIo.execute(()->{
            EpgProgramme programme=null;
            try{programme=guide.current(row.sourceId,row.key,System.currentTimeMillis());}catch(RuntimeException ignored){}
            final EpgProgramme result=programme;
            runOnUiThread(()->{
                guideLookupBusy=false;
                if(isDestroyed()||!started)return;
                if(ticket==guideSelection)setProgramme(result);else lookupProgramme();
            });
        });
    }
    private void guideToast(int resource){android.widget.Toast.makeText(this,resource,android.widget.Toast.LENGTH_SHORT).show();}
    private interface GuideJob{boolean run()throws Exception;}
    private void guideJob(GuideJob job,boolean notify){guideJob(job,notify,null);}
    private void guideJob(GuideJob job,boolean notify,java.util.function.Supplier<List<app.lunatv.player.data.EpgSync.Result>> pass){
        if(!started||isDestroyed())return;
        if(guideBusy){if(notify)guideToast(R.string.epg_busy);else guidePending=true;return;}
        guideBusy=true;
        guideIo.execute(()->{
            boolean failed=false;List<EpgFeedInfo> registry=null;
            try{failed=job.run();}catch(Exception e){failed=true;}
            try{registry=guide.feeds();}catch(RuntimeException e){failed=true;}
            final boolean error=failed;final List<EpgFeedInfo> feeds=registry;
            runOnUiThread(()->{
                guideBusy=false;
                if(isDestroyed())return;
                if(feeds!=null){guideRegistry=feeds;guideRegistryLoaded=true;}
                List<app.lunatv.player.data.EpgSync.Result> results=pass==null?null:pass.get();
                int successes=0,failures=0;
                if(results!=null)for(app.lunatv.player.data.EpgSync.Result result:results){
                    if(!result.feedId.isEmpty())guidePassResults.put(result.feedId,result);
                    if(result.failure==null)successes++;else failures++;
                }
                if(!started)return;
                settingsPanel.refresh();
                if(notify){
                    if(results!=null)android.widget.Toast.makeText(this,getString(R.string.epg_pass_result,successes,failures),android.widget.Toast.LENGTH_LONG).show();
                    else guideToast(error?R.string.epg_failed:R.string.epg_updated);
                }
                guideSelection++;lookupProgramme();
                if(!full)guideGrid.reload();else if(channelDrawer.isOpen())channelDrawer.refreshGuide();
                if(guideForcePending){guidePending=false;requestGuideUpdate(true,true);}
                else if(guidePending){guidePending=false;requestGuideUpdate(false,false);}
            });
        });
    }
    private void requestGuideUpdate(boolean force,boolean notify){
        if(!started||isDestroyed())return;
        if(guideBusy){
            if(force){guideForcePending=true;guideToast(R.string.epg_busy);}else guidePending=true;
            return;
        }
        final boolean manual=force||guideForcePending;
        guideForcePending=false;guidePending=false;
        int hours=epgSettings.intervalHours(),past=epgSettings.pastDays(),future=epgSettings.futureDays();
        java.util.concurrent.atomic.AtomicReference<List<app.lunatv.player.data.EpgSync.Result>> pass=new java.util.concurrent.atomic.AtomicReference<>();
        guideJob(()->{
            List<app.lunatv.player.data.EpgSync.Result> results=guide.update(manual,System.currentTimeMillis(),hours,past,future);
            pass.set(results);
            for(app.lunatv.player.data.EpgSync.Result result:results)if(result.failure!=null)return true;
            return false;
        },notify||manual,pass::get);
    }
    private void chooseEpgSettings(){
        settingsPage(R.string.epg_title,()->Arrays.asList(
            setting(R.string.epg_refresh,null,()->requestGuideUpdate(true,true)),
            setting(R.string.epg_add,null,this::addGuideSource),
            setting(R.string.epg_manage,guideRegistryLoaded?Integer.toString(guideRegistry.size()):getString(R.string.loading),this::manageGuideSources),
            setting(R.string.epg_mapping,selectedRow==null?getString(R.string.epg_select_channel):selectedRow.displayChannel().name,this::openManualMapping),
            setting(R.string.epg_interval,epgSettings.intervalHours()==0?getString(R.string.player_off):getString(R.string.epg_hours,epgSettings.intervalHours()),
                ()->chooseGuideValue(R.string.epg_interval,new int[]{0,1,3,6,12,24,48,72,168},epgSettings.intervalHours(),true,epgSettings::setIntervalHours)),
            setting(R.string.epg_past,getString(R.string.epg_days,epgSettings.pastDays()),
                ()->chooseGuideValue(R.string.epg_past,new int[]{0,1,3,7,14,30},epgSettings.pastDays(),false,epgSettings::setPastDays)),
            setting(R.string.epg_future,getString(R.string.epg_days,epgSettings.futureDays()),
                ()->chooseGuideValue(R.string.epg_future,new int[]{1,3,7,14,30},epgSettings.futureDays(),false,epgSettings::setFutureDays))));
    }
    private interface IntSetting{void set(int value);}
    private void chooseGuideValue(int title,int[] values,int current,boolean hours,IntSetting setting){
        String[] labels=new String[values.length];int selected=-1;
        for(int i=0;i<values.length;i++){
            labels[i]=hours&&values[i]==0?getString(R.string.player_off):getString(hours?R.string.epg_hours:R.string.epg_days,values[i]);
            if(values[i]==current)selected=i;
        }
        choices(title,labels,Math.max(0,selected),which->{setting.set(values[which]);
            guideGrid.setBounds(System.currentTimeMillis(),epgSettings.pastDays(),epgSettings.futureDays());requestGuideUpdate(false,false);});
    }
    private EpgFeedInfo guideInfo(String id){
        for(EpgFeedInfo feed:guideRegistry)if(feed.id.equals(id))return feed;return null;
    }
    private String guideOrigin(EpgFeedInfo feed){
        if(feed.ownerSource==null)return getString(R.string.epg_independent);
        return getString(R.string.epg_discovered,feed.ownerName==null||feed.ownerName.isEmpty()?getString(R.string.settings_playlists):feed.ownerName);
    }
    private String guideName(EpgFeedInfo feed){return feed.name.isEmpty()?"XMLTV":feed.name;}
    private String guidePassLabel(String id){
        app.lunatv.player.data.EpgSync.Result result=guidePassResults.get(id);
        if(result==null)return "";
        return " · "+(result.failure==null?getString(R.string.epg_feed_result,result.programmes):getString(R.string.epg_feed_error,result.failure.name()));
    }
    private void manageGuideSources(){
        settingsPage(R.string.epg_manage,()->{
            List<SettingsPanel.Row> rows=new ArrayList<>();
            for(EpgFeedInfo feed:guideRegistry)rows.add(new SettingsPanel.Row(guideName(feed),guideOrigin(feed)+" · "+onOff(feed.active())+guidePassLabel(feed.id),()->guideDetails(feed.id)));
            if(rows.isEmpty())rows.add(setting(guideRegistryLoaded?R.string.epg_add:R.string.loading,null,()->{if(guideRegistryLoaded)addGuideSource();}));
            return rows;
        });
    }
    private void guideDetails(String id){
        settingsPage(R.string.epg_manage,()->{
            EpgFeedInfo f=guideInfo(id);
            if(f==null)return Arrays.asList(setting(R.string.source_missing,null,settingsPanel::back));
            List<SettingsPanel.Row> rows=new ArrayList<>();
            rows.add(new SettingsPanel.Row(guideName(f),guideOrigin(f),()->guideProperties(f)));
            rows.add(setting(R.string.source_enabled,onOff(f.enabled),()->guideJob(()->{guide.configure(id,f.name,!f.enabled,f.priority,f.shiftMinutes);return false;},true)));
            rows.add(setting(R.string.epg_priority,Integer.toString(f.priority),()->guideProperties(f)));
            rows.add(setting(R.string.epg_shift,getString(R.string.epg_minutes,f.shiftMinutes),()->guideProperties(f)));
            String last=f.updatedAt<=0?getString(R.string.player_unknown):java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(f.updatedAt));
            rows.add(setting(R.string.epg_refresh,last+guidePassLabel(id),()->{
                if(!f.active()){guideToast(R.string.source_disabled);return;}
                int past=epgSettings.pastDays(),future=epgSettings.futureDays();
                guideJob(()->{guide.refreshOne(id,System.currentTimeMillis(),past,future);return false;},true);
            }));
            if(f.ownerSource==null){
                rows.add(setting(R.string.source_edit,null,()->editGuideAddress(f)));
                rows.add(setting(R.string.source_delete,null,()->{
                    if(guideBusy){guideToast(R.string.epg_busy);return;}
                    new AlertDialog.Builder(this).setTitle(R.string.source_delete).setMessage(R.string.epg_delete_confirm)
                        .setNegativeButton(android.R.string.cancel,null).setPositiveButton(R.string.source_delete,(d,w)->
                            guideJob(()->{guide.deleteIndependent(id);return false;},true)).show();
                }));
            }else rows.add(setting(R.string.source_endpoint,getString(R.string.epg_address_managed),()->guideToast(R.string.epg_address_managed)));
            return rows;
        });
    }
    private Integer numberField(EditText field,int min,int max){
        try{
            int n=Integer.parseInt(field.getText().toString().trim());
            if(n>=min&&n<=max)return n;
        }catch(NumberFormatException ignored){}
        field.setError(getString(R.string.epg_range,min,max));return null;
    }
    private EditText integerField(LinearLayout form,int hint,int current){
        EditText field=field(form,hint,false,false);
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        field.setText(Integer.toString(current));return field;
    }
    private void guideProperties(EpgFeedInfo feed){
        if(guideBusy){guideToast(R.string.epg_busy);return;}
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
        EditText name=field(form,R.string.source_name,false,false);name.setText(feed.name);
        form.addView(label(getString(R.string.epg_priority),15,color(R.color.text_secondary)));
        EditText priority=integerField(form,R.string.epg_priority,feed.priority);
        form.addView(label(getString(R.string.epg_shift),15,color(R.color.text_secondary)));
        EditText shift=integerField(form,R.string.epg_shift,feed.shiftMinutes);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.epg_properties).setView(form)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            Integer rank=numberField(priority,0,10000),minutes=numberField(shift,-1440,1440);
            if(rank==null||minutes==null)return;
            String value=name.getText().toString().trim();if(value.isEmpty())value="XMLTV";
            final String saved=value;
            if(guideBusy){guideToast(R.string.epg_busy);return;}
            dialog.dismiss();guideJob(()->{guide.configure(feed.id,saved,feed.enabled,rank,minutes);return false;},true);
        }));dialog.show();
    }
    private void editGuideAddress(EpgFeedInfo feed){
        if(guideBusy){guideToast(R.string.epg_busy);return;}
        Object page=settingsPanel.pageToken();
        guideReadIo.execute(()->{
            EpgSource old=null;try{old=guide.source(feed.id);}catch(RuntimeException ignored){}
            final EpgSource value=old;
            runOnUiThread(()->{
                if(isDestroyed()||!started||!settingsPanel.isCurrent(page))return;
                if(value==null){guideToast(R.string.epg_failed);return;}
                guideAddressDialog(value);
            });
        });
    }
    private void addGuideSource(){guideAddressDialog(null);}
    private void guideAddressDialog(EpgSource old){
        if(guideBusy){guideToast(R.string.epg_busy);return;}
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
        EditText name=old==null?field(form,R.string.source_name,false,false):null;
        EditText endpoint=field(form,R.string.source_endpoint,false,true);
        if(old!=null)endpoint.setText(old.endpoint);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(old==null?R.string.epg_add:R.string.source_edit).setView(form)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(v->{
            if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
                okhttp3.HttpUrl url=okhttp3.HttpUrl.parse(endpoint.getText().toString().trim());
                if(url==null||!url.username().isEmpty()||!url.password().isEmpty()){endpoint.setError(getString(R.string.invalid_url));return;}
                if(guideBusy){guideToast(R.string.epg_busy);return;}
                final String address=url.newBuilder().fragment(null).build().toString();
                String title=name==null?"XMLTV":name.getText().toString().trim();
                EpgSource feed=old==null?new EpgSource(UUID.randomUUID().toString(),title.isEmpty()?"XMLTV":title,address,true,100,0,0):null;
                int past=epgSettings.pastDays(),future=epgSettings.futureDays();dialog.dismiss();
                guideJob(()->{
                    if(old==null){guide.add(feed);guide.refreshOne(feed.id,System.currentTimeMillis(),past,future);}
                    else guide.editEndpoint(old,address,System.currentTimeMillis(),past,future);
                    return false;
                },true);
            });
        });
        dialog.setOnDismissListener(d->endpoint.setText(""));dialog.show();
    }
    private void openManualMapping(){
        StoredChannel row=selectedRow;
        if(row==null){guideToast(R.string.epg_select_channel);return;}
        Object page=settingsPanel.pageToken();
        guideReadIo.execute(()->{
            EpgMatch binding=null;boolean success=false;
            try{binding=guide.manualBinding(row.sourceId,row.key);success=true;}catch(RuntimeException ignored){}
            final EpgMatch old=binding;final boolean ready=success;
            runOnUiThread(()->{
                if(isDestroyed()||!started||!settingsPanel.isCurrent(page))return;
                if(!ready){guideToast(R.string.epg_failed);return;}
                mappingPage(row,old);
            });
        });
    }
    private void mappingPage(StoredChannel row,EpgMatch old){
        settingsPage(R.string.epg_mapping,()->{
            List<SettingsPanel.Row> rows=new ArrayList<>();
            rows.add(new SettingsPanel.Row(row.displayChannel().name,old==null?getString(R.string.player_auto):old.channelId,()->{}));
            rows.add(setting(R.string.epg_automatic,null,()->{
                if(guideBusy){guideToast(R.string.epg_busy);return;}
                settingsPanel.back();guideJob(()->{guide.unbind(row.sourceId,row.key);return false;},true);
            }));
            if(old!=null)rows.add(setting(R.string.epg_shift,getString(R.string.epg_minutes,old.shiftMinutes),
                ()->mappingShift(row,old.feedId,old.channelId,old.shiftMinutes,false)));
            for(EpgFeedInfo feed:guideRegistry)if(feed.active())rows.add(new SettingsPanel.Row(guideName(feed),guideOrigin(feed),
                ()->searchGuideChannels(row,feed.id,"",0,old)));
            return rows;
        });
    }
    private void searchGuideChannels(StoredChannel row,String feed,String query,int offset,EpgMatch old){
        Object page=settingsPanel.pageToken();
        guideReadIo.execute(()->{
            List<EpgChannel> result=null;
            try{result=guide.searchChannels(feed,query,51,offset);}catch(RuntimeException ignored){}
            final List<EpgChannel> found=result;
            runOnUiThread(()->{
                if(isDestroyed()||!started||!settingsPanel.isCurrent(page))return;
                if(found==null){guideToast(R.string.epg_failed);return;}
                settingsPage(R.string.epg_choose_channel,()->{
                    List<SettingsPanel.Row> rows=new ArrayList<>();
                    rows.add(setting(R.string.epg_search,query,()->{
                        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
                        EditText input=field(form,R.string.epg_search,false,false);input.setText(query);
                        new AlertDialog.Builder(this).setTitle(R.string.epg_search).setView(form)
                            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,(d,w)->{
                                String value=input.getText().toString().trim();settingsPanel.back();searchGuideChannels(row,feed,value,0,old);
                            }).show();
                    }));
                    if(offset>0)rows.add(setting(R.string.player_previous,null,()->{settingsPanel.back();searchGuideChannels(row,feed,query,Math.max(0,offset-50),old);}));
                    for(int i=0;i<Math.min(50,found.size());i++){
                        EpgChannel channel=found.get(i);
                        String name=channel.displayNames.isEmpty()?channel.id:channel.displayNames.get(0);
                        rows.add(new SettingsPanel.Row(name,channel.id,()->mappingShift(row,feed,channel.id,
                            old!=null&&old.feedId.equals(feed)&&old.channelId.equals(channel.id)?old.shiftMinutes:0,true)));
                    }
                    if(found.size()>50)rows.add(setting(R.string.player_next,null,()->{settingsPanel.back();searchGuideChannels(row,feed,query,offset+50,old);}));
                    if(found.isEmpty())rows.add(setting(R.string.no_channels,null,()->{}));
                    return rows;
                });
            });
        });
    }
    private void mappingShift(StoredChannel row,String feed,String channel,int shift,boolean fromSearch){
        if(guideBusy){guideToast(R.string.epg_busy);return;}
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
        form.addView(label(getString(R.string.epg_shift),15,color(R.color.text_secondary)));
        EditText minutes=integerField(form,R.string.epg_shift,shift);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.epg_mapping).setView(form)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            Integer value=numberField(minutes,-1440,1440);if(value==null)return;
            if(guideBusy){guideToast(R.string.epg_busy);return;}
            dialog.dismiss();
            // The mapping page carries a snapshot of the old binding. Return to EPG settings after saving.
            settingsPanel.back();if(fromSearch)settingsPanel.back();
            guideJob(()->{guide.bind(row.sourceId,row.key,feed,channel,value);return false;},true);
        }));dialog.show();
    }
    private void chooseSource(){
        if(!sourceActionReady())return;
        String[] names={"M3U / M3U8","Xtream Codes","Stalker Portal","VPortal"};
        new AlertDialog.Builder(this).setTitle(R.string.source_add).setItems(names,(d,which)->sourceDialog(IptvSource.Type.values()[which]))
            .setNegativeButton(android.R.string.cancel,null).show();
    }
    private EditText field(LinearLayout container,int hint,boolean secret,boolean uri){
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint(hint);input.setSaveEnabled(false);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|(secret?android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD:
            uri?android.text.InputType.TYPE_TEXT_VARIATION_URI:android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        container.addView(input,new LinearLayout.LayoutParams(-1,-2));return input;
    }
    private void sourceDialog(IptvSource.Type type){sourceDialog(type,null,null);}
    private android.widget.Spinner sourceOption(LinearLayout form,int label,String[] values,int selected){
        TextView title=label(getString(label),15,color(R.color.text_secondary));form.addView(title);
        android.widget.Spinner spinner=new android.widget.Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0,Math.min(selected,values.length-1)));form.addView(spinner);return spinner;
    }
    private void sourceDialog(IptvSource.Type type,StoredSource existing,SourceConfiguration old){
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
        EditText name=field(form,R.string.source_name,false,false),endpoint=field(form,R.string.source_endpoint,type==IptvSource.Type.VPORTAL,true);
        EditText user=type==IptvSource.Type.XTREAM?field(form,R.string.source_username,false,false):null;
        EditText password=type==IptvSource.Type.XTREAM?field(form,R.string.source_password,true,false):null;
        EditText mac=type==IptvSource.Type.STALKER?field(form,R.string.source_mac,false,false):null;
        String[] formats={"AUTO","TS","HLS"},modes={"PAGED","ALL"};
        android.widget.Spinner format=type==IptvSource.Type.XTREAM?sourceOption(form,R.string.source_format,formats,old==null?0:Arrays.asList(formats).indexOf(old.outputFormat)):null;
        android.widget.Spinner mode=type==IptvSource.Type.STALKER?sourceOption(form,R.string.source_catalogue_mode,
            new String[]{getString(R.string.source_paged),getString(R.string.source_all)},old==null?1:Arrays.asList(modes).indexOf(old.catalogueMode)):null;
        if(existing!=null)name.setText(existing.name);
        if(old!=null){
            endpoint.setText(type==IptvSource.Type.VPORTAL?"portal::[key:"+old.password+"]"+old.source.endpoint:old.source.endpoint);
            if(user!=null){user.setText(old.username);password.setText(old.password);}
            if(mac!=null)mac.setText(old.registeredMac);
        }
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(existing==null?R.string.source_add:R.string.source_edit).setView(scroll)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
        dialog.setOnShowListener(v->{
            if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            if(!sourceActionReady())return;
            String url=endpoint.getText().toString().trim();
            if(type!=IptvSource.Type.VPORTAL&&okhttp3.HttpUrl.parse(url)==null){endpoint.setError(getString(R.string.invalid_url));return;}
            if(user!=null&&(user.getText().length()==0||password.getText().length()==0)){
                user.setError(getString(R.string.source_credentials_required));return;
            }
            if(mac!=null&&!mac.getText().toString().trim().matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")){
                mac.setError(getString(R.string.source_credentials_required));return;
            }
            String label=name.getText().toString().trim();
            if(label.isEmpty())label=sourceType(type);
            if(type==IptvSource.Type.VPORTAL){
                final SourceConfiguration library;
                try{library=app.lunatv.player.data.VPortalLink.parse(url).configuration(existing==null?UUID.randomUUID().toString():existing.id,label);}
                catch(app.lunatv.player.data.SourceException ex){endpoint.setError(getString(R.string.invalid_url));return;}
                dialog.dismiss();
                if(existing==null)sourceJob(()->{sources.add(library);return false;},null);
                else sourceJob(()->{sources.edit(existing,old,library);return false;},existing.id);
                return;
            }
            IptvSource config=new IptvSource(existing==null?UUID.randomUUID().toString():existing.id,type,label,url,
                old==null?Collections.emptyMap():old.source.requestHeaders);
            SourceConfiguration credentials=new SourceConfiguration(config,user==null?"":user.getText().toString(),
                password==null?"":password.getText().toString(),mac==null?"":mac.getText().toString().trim(),
                format==null?"AUTO":formats[format.getSelectedItemPosition()],mode==null?"PAGED":modes[mode.getSelectedItemPosition()]);
            dialog.dismiss();
            if(existing==null)sourceJob(()->sources.add(credentials),null);
            else sourceJob(()->sources.edit(existing,old,credentials),existing.id);
        });});
        dialog.setOnDismissListener(d->{if(password!=null)password.setText("");endpoint.setText("");if(user!=null)user.setText("");if(mac!=null)mac.setText("");});
        dialog.show();
    }
    private interface CatalogueJob{boolean run()throws Exception;}
    private long catalogueJobId;
    private void catalogueJob(CatalogueJob job){catalogueJob(job,null);}
    private void catalogueJob(CatalogueJob job,String retuneId){catalogueJob(job,retuneId,true);}
    private void catalogueJob(CatalogueJob job,String retuneId,boolean refreshGuide){
        if(!sourceActionReady())return;
        final long jobId=++catalogueJobId;
        load.setEnabled(false);refreshSources.setEnabled(false);status.setText(R.string.loading);settingsPanel.setProgress(getString(R.string.loading));
        io.execute(()->{
            try(CatalogueProgress.Scope progress=CatalogueProgress.capture(update->runOnUiThread(()->{
                if(isDestroyed()||jobId!=catalogueJobId)return;
                String label=CatalogueProgressText.format(this,update);status.setText(label);settingsPanel.setProgress(label);
            }))){
                boolean failed=job.run();List<StoredChannel> list=sources.navigationChannels();List<StoredSource> registry=sources.sources();
                runOnUiThread(()->{
                    if(isDestroyed()||jobId!=catalogueJobId)return;
                    catalogueJobId++;settingsPanel.setProgress(null);
                    load.setEnabled(true);refreshSources.setEnabled(true);
                    sourceRegistry=registry;registryLoaded=true;showChannels(list,retuneId);settingsPanel.refresh();
                    if(failed){status.setText(R.string.catalogue_incomplete);if(settingsPanel.isOpen())guideToast(R.string.catalogue_incomplete);}
                    if(refreshGuide&&started)requestGuideUpdate(false,false);
                    if(refreshGuide&&!settingsPanel.isOpen()&&!channelDrawer.isOpen()&&!full)groupList.requestFocus();
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(isDestroyed()||jobId!=catalogueJobId)return;
                    catalogueJobId++;settingsPanel.setProgress(null);
                    load.setEnabled(true);refreshSources.setEnabled(true);status.setText(R.string.load_failed);
                    if(settingsPanel.isOpen())guideToast(R.string.load_failed);
                });
            }
        });
    }
    private void refreshSources(){
        catalogueJob(()->{
            boolean failed=false;
            for(StoredSource source:sources.sources())if(source.enabled){
                try{if(sources.refresh(source.id))failed=true;}catch(Exception ex){failed=true;}
            }
            return failed;
        });
    }
    private void showChannels(List<StoredChannel> channels){showChannels(channels,null);}
    private long catalogueViewTicket;
    private void showChannels(List<StoredChannel> channels,String retuneId){
        long request=++catalogueViewTicket;StoredChannel selectedAtRead=selectedRow;
        if(selectedAtRead!=null)for(int i=0;i<channels.size();i++){
            StoredChannel candidate=channels.get(i);
            if(!candidate.protectedLoaded&&candidate.sourceId.equals(selectedAtRead.sourceId)&&candidate.key.equals(selectedAtRead.key)){
                final int index=i;
                io.execute(()->{try{StoredChannel fresh=sources.enabledChannel(candidate.sourceId,candidate.key);List<StoredChannel> ready=new ArrayList<>(channels);if(fresh==null)ready.remove(index);else ready.set(index,fresh);runOnUiThread(()->{if(!isDestroyed()&&request==catalogueViewTicket)showChannels(ready,retuneId);});}catch(RuntimeException failure){runOnUiThread(()->{if(!isDestroyed()&&request==catalogueViewTicket)status.setText(R.string.load_failed);});}});return;
            }
        }

        boolean retryFocused=retryCatalogue.hasFocus();
        catalogueRecovery.invalidate();retryCatalogue.setVisibility(View.GONE);
        long applyStart=SystemClock.elapsedRealtime();StoredChannel previous=selectedRow;Channel replacement=null;
        String oldGroup=navigation.browsingGroup();
        navigation.replace(channels,sourceRegistry);
        if(startupNavigationPending){
            startupNavigationPending=false;
            navigation.restoreBrowsing(liveNavigationPrefs.getString("group",ChannelNavigation.ALL),
                liveNavigationPrefs.getString("focus",null),lastLiveIdentity);
        }
        displays.clear();channelRows.clear();
        for(StoredChannel row:channels){
            Channel display=row.displayChannel();displays.put(ChannelNavigation.identity(row),display);channelRows.put(display,row);
            if(previous!=null&&!row.preferences.hidden&&previous.sourceId.equals(row.sourceId)&&previous.key.equals(row.key))replacement=display;
        }
        rebuildGroupList();renderGroup(oldGroup.equals(navigation.browsingGroup()));
        StoredChannel next=replacement==null?null:channelRows.get(replacement);
        LiveCataloguePolicy.Change change=LiveCataloguePolicy.change(previous!=null,next!=null,
            previous!=null&&previous.samePlayback(next),previous!=null&&previous.sourceId.equals(retuneId));
        switch(change){
            case KEEP:case RETUNE:
                boolean autoplay=viewingWantsPlayback();
                selected=replacement;selectedRow=next;
                guideGrid.setPlaying(shown.indexOf(replacement));
                if(started&&!reminderLaunch.pending()&&(change==LiveCataloguePolicy.Change.RETUNE||playback==null))tune(replacement,autoplay);
                else{
                    title.setText(replacement.name);osdTitle.setText(replacement.number.isEmpty()?replacement.name:replacement.number+"  "+replacement.name);
                    guideSelection++;setProgramme(null);lookupProgramme();
                }
                break;
            case LOST:
                clearLostLiveChannel();
                break;
            default:break;
        }
        if(channelDrawer.isOpen())channelDrawer.refresh();
        android.util.Log.i("LunaCatalogue","navigation applied rows="+channels.size()+" groups="+groups.size()+" uiMs="+(SystemClock.elapsedRealtime()-applyStart));
        if(selected==null)title.setText(R.string.empty_guide);
        if(retryFocused&&started&&!full&&!settingsPanel.isOpen()&&!channelDrawer.isOpen()){
            if(!shown.isEmpty())guideGrid.requestFocus();
            else if(!navigation.inGroup(ChannelNavigation.ALL).isEmpty())focusGroups();
            else load.requestFocus();
        }
        applyReminderLive(true);
    }
    private void clearLostLiveChannel(){
        selected=null;selectedRow=null;guideGrid.setPlaying(-1);guideSelection++;setProgramme(null);
        if(playback!=null){playback.release();playback=null;}
        stopTimeshift();refreshController.idle();
        resumeAutoplay=true;
        title.setText(R.string.empty_guide);videoMessage.setText("");videoMessage.setVisibility(View.GONE);
        osdTitle.setText("");osdGroup.setText("");osdFormat.setText("");osdState.setText("");
        pauseButton.setText(R.string.player_play);
        status.setText(shown.isEmpty()?R.string.no_channels:R.string.player_idle);
        if(full)setFull(false);else hideOsd();
        focusAfterLiveLoss=true;restoreFocusAfterLiveLoss();
    }
    private void restoreFocusAfterLiveLoss(){
        if(!focusAfterLiveLoss)return;
        if(selected!=null||full){focusAfterLiveLoss=false;return;}
        LiveCataloguePolicy.Focus target=LiveCataloguePolicy.afterLoss(started,settingsPanel.isOpen(),
            !shown.isEmpty(),!navigation.inGroup(ChannelNavigation.ALL).isEmpty());
        switch(target){
            case DEFER:return;
            case CHANNELS:guideGrid.requestFocus();break;
            case ADD_SOURCE:if(load.isEnabled())load.requestFocus();else focusGroups();break;
            case GROUPS:focusGroups();break;
        }
        focusAfterLiveLoss=false;
    }
    private void requestViewport(long ticket,long from,long until,int first,int count){
        if(!started||full||isDestroyed()||first<0||first+count>shown.size())return;
        if(viewportTask!=null)viewportTask.cancel(true);
        List<StoredChannel> rows=new ArrayList<>();
        for(int i=first;i<first+count;i++){
            StoredChannel row=channelRows.get(shown.get(i));if(row==null){guideGrid.accept(ticket,first,null);return;}rows.add(row);
        }
        viewportTask=viewportIo.submit(()->{
            List<List<EpgProgramme>> result=null;
            try{result=guide.viewport(rows,from,until);}catch(RuntimeException ignored){}
            if(Thread.currentThread().isInterrupted())return;
            final List<List<EpgProgramme>> loaded=result;
            runOnUiThread(()->{if(started&&!full&&!isDestroyed())guideGrid.accept(ticket,first,loaded);});
        });
    }
    private void showFocusedProgramme(int row,EpgProgramme p,boolean loaded){
        if(focusedProgramme==null)return;
        if(row<0||row>=shown.size()){focusedProgramme.show("",null,true);updateFavoriteButton(null);return;}
        navigation.remember(row);updateFavoriteButton(channelRows.get(shown.get(row)));
        focusedProgramme.show(shown.get(row).name,p,loaded,guideGrid!=null&&guideGrid.loadFailed());
    }
    private void showGuideDetails(){
        EpgProgramme programme=focusedProgramme.programme();int index=navigation.focusedIndex();
        if(programme==null||index<0||index>=shown.size())return;
        showArchiveProgramme(channelRows.get(shown.get(index)),programme,focusedProgramme.fullText());
    }
    private enum ProgrammeAction { REMINDER, RECORD, ARCHIVE }
    private StoredChannel currentProgrammeChannel(StoredChannel row){
        if(row==null)return null;
        Channel display=displays.get(ChannelNavigation.identity(row));
        StoredChannel current=display==null?null:channelRows.get(display);
        return current==null||current.preferences.hidden?null:current;
    }
    private boolean programmeActionAvailable(ProgrammeAction action,StoredChannel row,EpgProgramme programme,long now){
        if(row==null||programme==null||!EpgActionPolicy.validRange(programme.startMillis,programme.endMillis,now))return false;
        AppServices services=AppServices.get(this);
        switch(action){
            case REMINDER:return services.reminderSettings.enabled()&&EpgActionPolicy.canRemind(programme.startMillis,programme.endMillis,now);
            case RECORD:return services.dvrSettings.enabled()&&EpgActionPolicy.canRecord(programme.startMillis,programme.endMillis,now,
                services.dvrSettings.beforeMinutes(),services.dvrSettings.afterMinutes());
            case ARCHIVE:return services.catchupSettings.enabled()&&app.lunatv.player.data.CatchupService.availability(row,programme.startMillis,programme.endMillis,now)==app.lunatv.player.data.CatchupPolicy.Availability.AVAILABLE;
            default:return false;
        }
    }
    private void runProgrammeAction(ProgrammeAction action,StoredChannel row,EpgProgramme programme){
        if(!started||isDestroyed())return;
        StoredChannel current=currentProgrammeChannel(row);
        if(!programmeActionAvailable(action,current,programme,System.currentTimeMillis())){guideToast(R.string.load_failed);return;}
        switch(action){
            case REMINDER:openScreen(app.lunatv.player.ui.RemindersActivity.intent(this,current,programme));break;
            case RECORD:openScreen(app.lunatv.player.ui.DvrActivity.programmeIntent(this,current,programme));break;
            case ARCHIVE:openScreenForResult(app.lunatv.player.ui.VodPlayerActivity.archiveIntent(this,current.sourceId,current.key,programme),204);break;
        }
    }
    private long programmeDialogTicket;
    private void showArchiveProgramme(StoredChannel row,EpgProgramme programme,String text){
        if(!started||row==null)return;long request=++programmeDialogTicket;
        if(!row.protectedLoaded){long catalogue=catalogueViewTicket;io.execute(()->{try{StoredChannel fresh=sources.enabledChannel(row.sourceId,row.key);runOnUiThread(()->{if(!started||isDestroyed()||request!=programmeDialogTicket||catalogue!=catalogueViewTicket)return;Channel display=displays.get(ChannelNavigation.identity(row));if(fresh==null||display==null){guideToast(R.string.load_failed);return;}channelRows.put(display,fresh);showArchiveProgramme(fresh,programme,text);});}catch(RuntimeException failure){runOnUiThread(()->{if(started&&request==programmeDialogTicket)guideToast(R.string.load_failed);});}});return;}

        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(programme.title).setMessage(text).setPositiveButton(android.R.string.ok,null);
        long now=System.currentTimeMillis();
        StoredChannel current=currentProgrammeChannel(row);
        if(programmeActionAvailable(ProgrammeAction.REMINDER,current,programme,now))
            dialog.setNeutralButton(R.string.rm_add,(d,w)->runProgrammeAction(ProgrammeAction.REMINDER,row,programme));
        if(programmeActionAvailable(ProgrammeAction.RECORD,current,programme,now))
            dialog.setNegativeButton(R.string.dvr_epg_record,(d,w)->runProgrammeAction(ProgrammeAction.RECORD,row,programme));
        if(programmeActionAvailable(ProgrammeAction.ARCHIVE,current,programme,now))
            dialog.setNeutralButton(R.string.archive_play,(d,w)->runProgrammeAction(ProgrammeAction.ARCHIVE,row,programme));
        dialog.show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==206&&result==RESULT_OK&&data!=null&&data.getBooleanExtra("settings_restored",false)){recreate();return;}
        if(request==206){io.execute(()->{try{List<StoredChannel> channels=sources.navigationChannels();List<StoredSource> registry=sources.sources();runOnUiThread(()->{if(!isDestroyed()){sourceRegistry=registry;registryLoaded=true;showChannels(channels);settingsPanel.refresh();}});}catch(RuntimeException unavailable){runOnUiThread(()->{if(!isDestroyed())guideToast(R.string.load_failed);});}});}
        if(result==RESULT_OK&&data!=null&&(request==204&&data.getBooleanExtra("archive_live",false)||request==205&&data.getBooleanExtra("multiview_live",false))){
            if(!openExternalLive(data.getStringExtra("source"),data.getStringExtra("channel_key")))guideToast(R.string.load_failed);
        }
    }
    private void activateGuideRow(int row,EpgProgramme programme,boolean live){
        if(row<0||row>=shown.size())return;
        if(!live){
            if(programme!=null){
                showArchiveProgramme(channelRows.get(shown.get(row)),programme,programme.description.isEmpty()?getString(R.string.guide_no_description):programme.description);
            }else guideToast(R.string.guide_no_data);
            return;
        }
        Channel channel=shown.get(row);
        navigation.select(channelRows.get(channel));
        if(selected==channel&&playback!=null&&playback.state()!=PlaybackController.State.ERROR){setFull(true);return;}tune(channel);
    }
    private String groupLabel(ChannelNavigation.Group group){
        String name;
        if(ChannelNavigation.ALL.equals(group.id))name=getString(R.string.all_channels);
        else if(ChannelNavigation.FAVORITES.equals(group.id))name=getString(R.string.channels_favorites);
        else if(ChannelNavigation.HISTORY.equals(group.id))name=getString(R.string.channels_history);
        else if(ChannelNavigation.SEARCH.equals(group.id))name=getString(R.string.channels_search);
        else if(group.entireSource)name=group.sourceName;
        else name="  "+(group.name.isEmpty()?getString(R.string.group_ungrouped):group.name);
        return name+" ("+group.count+")";
    }
    private void rebuildGroupList(){
        groups=navigation.groups();List<String> labels=new ArrayList<>();
        for(ChannelNavigation.Group g:groups)labels.add(groupLabel(g));
        groupAdapter=rows(labels);groupList.setAdapter(groupAdapter);groupList.setSelection(navigation.groupIndex());
    }
    private void updateFavoriteButton(StoredChannel row){
        if(favoriteButton==null)return;
        boolean favorite=row!=null&&row.preferences.favorite;
        favoriteButton.setText(favorite?"★":"☆");
        favoriteButton.setContentDescription(getString(favorite?R.string.channels_remove_favorite:R.string.channels_add_favorite));
        favoriteButton.setEnabled(row!=null);
        if(channelContextButton!=null)channelContextButton.setEnabled(row!=null);
    }
    private void openFocusedChannelContext(){
        if(!started||!sourceActionReady())return;
        openGuideChannelContext(navigation.focusedIndex());
    }
    private void openGuideChannelContext(int index){
        if(!started||full||settingsPanel.isOpen()||!sourceActionReady()||index<0||index>=shown.size())return;
        StoredChannel row=channelRows.get(shown.get(index));
        if(row==null||row.preferences.hidden)return;
        openChannelContext(new ChannelContextTarget(row));
    }
    private void openDrawerChannelContext(StoredChannel row){
        if(!started||!full||!channelDrawer.isOpen()||settingsPanel.isOpen()||!sourceActionReady()||row==null||row.preferences.hidden)return;
        ChannelContextTarget target=new ChannelContextTarget(row);
        if(target.find(navigation.inGroup(ChannelNavigation.ALL))==null){guideToast(R.string.source_missing);return;}
        channelDrawer.close();
        openChannelContext(target);
    }
    private void openChannelContext(ChannelContextTarget target){
        settingsPage(R.string.channel_manage,()->channelContextRows(target));
    }
    private List<SettingsPanel.Row> channelContextRows(ChannelContextTarget target){
        StoredChannel row=target.find(navigation.inGroup(ChannelNavigation.ALL));
        if(row==null)return Arrays.asList(setting(R.string.source_missing,null,settingsPanel::back));
        Channel c=row.displayChannel();
        return Arrays.asList(
            setting(row.preferences.favorite?R.string.channels_remove_favorite:R.string.channels_add_favorite,c.name,
                ()->channelContextJob(target,false,current->sources.setFavorite(current.sourceId,current.key,!row.preferences.favorite))),
            setting(R.string.channel_rename,c.name,()->editChannelText(row,false,
                value->channelContextJob(target,true,current->sources.renameChannel(current.sourceId,current.key,value)))),
            setting(R.string.channel_group,c.group,()->editChannelText(row,true,
                value->channelContextJob(target,true,current->sources.groupChannel(current.sourceId,current.key,value)))),
            setting(R.string.channel_move_up,null,()->channelContextJob(target,true,current->sources.moveChannel(current.sourceId,current.key,-1))),
            setting(R.string.channel_move_down,null,()->channelContextJob(target,true,current->sources.moveChannel(current.sourceId,current.key,1))),
            setting(R.string.channel_hidden,onOff(false),()->channelContextJob(target,true,current->sources.hideChannel(current.sourceId,current.key,true))),
            setting(R.string.settings_parental,null,()->{
                StoredChannel current=target.find(navigation.inGroup(ChannelNavigation.ALL));
                if(current==null){guideToast(R.string.source_missing);return;}
                editParentalRule(app.lunatv.player.data.ParentalPolicy.Target.channel(current.sourceId,current.key),current.displayChannel().name);
            }));
    }
    private void channelContextJob(ChannelContextTarget target,boolean guarded,java.util.function.Consumer<StoredChannel> operation){
        if(!started||!sourceActionReady())return;
        Object page=settingsPanel.pageToken();
        Runnable execute=()->{
            if(!started||!settingsPanel.isCurrent(page)||!sourceActionReady())return;
            if(target.find(navigation.inGroup(ChannelNavigation.ALL))==null){guideToast(R.string.source_missing);return;}
            catalogueJob(()->{
                StoredChannel current=AppServices.get(this).database.enabledChannel(target.source,target.key);
                if(!target.matches(current))throw new IllegalArgumentException("Channel unavailable");
                operation.accept(current);return false;
            },null,false);
        };
        if(!guarded){execute.run();return;}
        if(parentalRulesUi!=null)parentalRulesUi.close();
        AppServices services=AppServices.get(this);
        parentalRulesUi=new app.lunatv.player.ui.ParentalPolicyUi(this,services.parental,services.parentalAccess,()->{});
        parentalRulesUi.authorize(execute);
    }
    private void toggleFocusedFavorite(){
        int index=navigation.focusedIndex();
        if(index<0||index>=shown.size())return;
        StoredChannel row=channelRows.get(shown.get(index));if(row==null)return;
        catalogueJob(()->{sources.setFavorite(row.sourceId,row.key,!row.preferences.favorite);return false;},null,false);
    }
    private void openChannelSearch(){
        LinearLayout form=column();form.setPadding(dp(18),0,dp(18),0);
        EditText query=field(form,R.string.channels_search_hint,false,false);
        query.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
        query.setText(navigation.searchQuery());
        new AlertDialog.Builder(this).setTitle(R.string.channels_search).setView(form)
            .setNegativeButton(android.R.string.cancel,null)
            .setNeutralButton(R.string.channels_clear_search,(d,w)->applyChannelSearch(""))
            .setPositiveButton(android.R.string.ok,(d,w)->applyChannelSearch(query.getText().toString())).show();
    }
    private void applyChannelSearch(String query){
        navigation.search(query);rebuildGroupList();renderGroup(false);guideGrid.requestFocus();
        if(channelDrawer.isOpen())channelDrawer.refresh();
    }
    private void focusGroups(){
        groupList.setSelection(navigation.groupIndex());groupList.requestFocus();
    }
    private void showGroup(int pos){
        if(pos<0||pos>=groups.size())return;
        String old=navigation.browsingGroup();navigation.browse(groups.get(pos).id);
        renderGroup(old.equals(navigation.browsingGroup()));
        if(groupAdapter!=null)groupAdapter.notifyDataSetChanged();
    }
    private void renderGroup(boolean preserveScroll){
        shown.clear();List<String> names=new ArrayList<>(),logos=new ArrayList<>();
        for(StoredChannel row:navigation.visible()){
            Channel display=displays.get(ChannelNavigation.identity(row));
            if(display==null)throw new IllegalStateException("Catalogue navigation mismatch");
            shown.add(display);logos.add(display.logo);names.add((row.preferences.favorite?"★  ":"")+(display.number.isEmpty()?display.name:display.number+"  "+display.name));
        }
        guideGrid.setCatalogue(System.currentTimeMillis(),epgSettings.pastDays(),epgSettings.futureDays(),
            names,logos,Math.max(0,navigation.focusedIndex()),preserveScroll);
        guideGrid.setPlaying(navigation.playingIndex());
        if(shown.isEmpty())status.setText(R.string.no_channels);
        else if(playback==null)status.setText("");
    }
    private void setFull(boolean value) {
        if(!value&&channelDrawer.isOpen())channelDrawer.close();
        full = value;focusedProgramme.setArtworkActive(started&&!value);guideGrid.setLogosActive(started&&!value);
        int visibility = value ? View.GONE : View.VISIBLE;
        groupPanel.setVisibility(visibility);
        LinearLayout.LayoutParams body=(LinearLayout.LayoutParams)rightPanel.getLayoutParams();body.leftMargin=value?0:dp(8);rightPanel.setLayoutParams(body);
        guideArea.setVisibility(visibility);guideGrid.setVisibility(visibility);previewDetails.setVisibility(visibility);
        if(value){guideGrid.deactivate();if(viewportTask!=null)viewportTask.cancel(true);}
        toolbar.setVisibility(visibility);
        title.setVisibility(visibility);guideProgramme.setVisibility(visibility);
        status.setVisibility(visibility);
        root.setPadding(value ? 0 : dp(18), value ? 0 : dp(14), value ? 0 : dp(18), value ? 0 : dp(14));
        updateAfrSession();
        if(value){videoFrame.requestFocus();if(playbackSettings.osdOnTune())showOsd(false);}else{hideOsd();guideGrid.reload();guideGrid.requestFocus();}
    }
    private void cancelChannelOk(){if(guideGrid!=null)guideGrid.cancelChannelOk();if(channelDrawer!=null)channelDrawer.cancelChannelOk();}
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)scheduleOsdHide();else{
            uiHandler.removeCallbacks(hideControls);remotePress.clear();cancelChannelOk();
        }
    }
    @Override public void onBackPressed() {
        cancelChannelOk();programmeDialogTicket++;
        if(settingsPanel!=null&&settingsPanel.isOpen()){settingsPanel.back();return;}
        if(channelDrawer!=null&&channelDrawer.isOpen()){channelDrawer.back();return;}
        if(full&&osd.getVisibility()==View.VISIBLE)hideOsd();
        else if(full)setFull(false);else if(focusedProgramme.hasFocus())guideGrid.requestFocus();else if(guideGrid.hasFocus())focusGroups();else super.onBackPressed();
    }
    @Override protected void onStart(){
        super.onStart();
        AppServices.get(this).dvrScheduler.refresh();
        AppServices.get(this).reminderScheduler.refresh();
        started=true;playbackForeground=false;android.util.Log.i("LunaCatalogue","Main start retainedRows="+shown.size()+" registryReady="+registryLoaded);
        if(!registryLoaded)readInitialCatalogue();
        focusedProgramme.setArtworkActive(!full);guideGrid.setLogosActive(!full);
        history.load(this::applyHistory);
        if(!full)guideGrid.reload();
        boolean reminderRequested=reminderLaunch.pending();applyReminderLive(registryLoaded);
        if(!reminderRequested&&selected!=null&&playback==null)tune(selected,resumeAutoplay);
        restoreFocusAfterLiveLoss();
        uiHandler.removeCallbacks(timeshiftTick);uiHandler.post(timeshiftTick);
        uiHandler.removeCallbacks(guideAutoTick);uiHandler.post(guideAutoTick);
        uiHandler.removeCallbacks(guideLookupTick);uiHandler.post(guideLookupTick);
        updateAfrSession();
    }
    @Override protected void onResume(){
        super.onResume();playbackForeground=true;
        if(!reminderLaunch.pending()&&selected!=null&&playback==null)tune(selected,resumeAutoplay);
        updateAfrSession();
    }
    private void saveBrowsing(){
        // Do not overwrite the saved selection if the initial catalogue read failed or is unfinished.
        if(registryLoaded&&!startupNavigationPending){
            liveNavigationPrefs.edit().putString("group",navigation.browsingGroup())
                .putString("focus",navigation.focusedIdentity()).apply();
        }
    }
    @Override protected void onStop() {
        saveBrowsing();
        started=false;playbackForeground=false;programmeDialogTicket++;focusedProgramme.setArtworkActive(false);guideGrid.setLogosActive(false);guideSelection++;guidePending=false;updateAfrSession();
        guideGrid.deactivate();if(viewportTask!=null)viewportTask.cancel(true);
        uiHandler.removeCallbacks(guideAutoTick);uiHandler.removeCallbacks(guideLookupTick);
        uiHandler.removeCallbacks(diagnosticsTick);
        if(streamInfoDialog!=null)streamInfoDialog.dismiss();
        if(dvrSettingsUi!=null)dvrSettingsUi.close();
        if(multiviewSettingsUi!=null)multiviewSettingsUi.close();
        if(reminderSettingsUi!=null)reminderSettingsUi.close();
        if(parentalSettingsUi!=null)parentalSettingsUi.close();
        if(parentalRulesUi!=null)parentalRulesUi.close();
        if(multiviewDialog!=null)multiviewDialog.dismiss();
        dismissTimeshiftSettingsDialog();
        if(settingsPanel!=null)settingsPanel.close();
        if(channelDrawer!=null)channelDrawer.close();
        hideOsd();
        remotePress.clear();
        if (playback != null) {
            resumeAutoplay=viewingWantsPlayback();playback.release();playback=null;
        }
        stopTimeshift();uiHandler.removeCallbacks(timeshiftTick);
        super.onStop();
    }
    @Override protected void onDestroy() {
        catalogueJobId++;catalogueRecovery.invalidate();
        if(channelDrawer!=null)channelDrawer.destroy();
        guideIo.shutdownNow();guideReadIo.shutdownNow();viewportIo.shutdownNow();io.shutdownNow();
        // Process-owned services remain valid for in-flight work and the next Activity.
        super.onDestroy();
    }
}
