package app.lunatv.player.playback;

import app.lunatv.player.data.ParentalPolicy;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import app.lunatv.player.model.Channel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import app.lunatv.player.data.SourceException;
import app.lunatv.player.data.EpgUpdatePolicy;

@UnstableApi
public final class PlaybackController {
    public enum State { IDLE, CONNECTING, BUFFERING, PLAYING, PAUSED, RETRYING, ERROR, ENDED, LOCKED }
    public interface Listener { void changed(State state,int attempt); }
    public interface StreamResolver { Channel resolve() throws SourceException; }
    public static final class Track {
        public final Tracks.Group group;
        public final int index;
        public final String label;
        public final boolean selected;
        private final String sourceId;
        Track(Tracks.Group group,int index,String label,String sourceId) {
            this.group=group;this.index=index;this.label=label;this.sourceId=sourceId;selected=group.isTrackSelected(index);
        }
    }
    private final app.lunatv.player.data.MultiviewSettings.Quality paneLimits;
    private boolean audioActive=true;
    private final app.lunatv.player.data.ParentalService parental;
    private final app.lunatv.player.ui.ParentalAccess parentalAccess;
    private final Runnable parentalChanged;
    private final Context context;
    private final PlayerView view;
    private final Listener listener;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ProgressWatchdog monitor=new ProgressWatchdog();
    private ExoPlayer player;
    private BufferProfile profile;
    private BufferProfile installedProfile;
    private AudioOutputMode audioOutput, installedAudioOutput;
    private TrackLanguage audioLanguage, subtitleLanguage;
    private final AdaptiveBufferPolicy adaptive=new AdaptiveBufferPolicy();
    private long rebufferStarted=-1;
    private boolean playedSource;
    private Channel channel;
    private String adaptiveKey="";
    private StreamResolver resolver;
    private DataSource.Factory localSource;
    private boolean heldSource;
    private ParentalPolicy.Target parentalTarget;
    private java.util.function.Consumer<Channel> liveStreamListener;
    public void setLiveStreamListener(java.util.function.Consumer<Channel> listener){liveStreamListener=listener;}
    private final ExecutorService resolverWorker=Executors.newSingleThreadExecutor();
    private final ResolutionGate resolutionGate=new ResolutionGate();
    private Future<?> resolving;
    private State state=State.IDLE;
    private boolean released, wantPlay, changing;
    private boolean finite;
    private long resumePosition;
    private long finiteDuration,clipDuration;
    public long positionMs(){long p=player!=null&&isCurrentSource(player)?Math.max(0,player.getCurrentPosition()):resumePosition;return clipDuration>0?Math.min(p,clipDuration):p;}
    public long durationMs(){long d=player!=null&&isCurrentSource(player)?player.getDuration():finiteDuration;long known=d>0?d:finiteDuration;return clipDuration>0?(known>0?Math.min(known,clipDuration):clipDuration):known;}
    public boolean seekable(){return !released&&!heldSource&&finite&&state!=State.ERROR&&state!=State.LOCKED&&player!=null&&isCurrentSource(player)&&durationMs()>0&&player.isCurrentMediaItemSeekable();}
    public void seekTo(long position){if(seekable()){resumePosition=Math.max(0,Math.min(position,Math.max(0,durationMs()-1)));monitor.reset();player.seekTo(resumePosition);syncState(player);}}
    private void capturePosition(){if(finite&&player!=null&&isCurrentSource(player)){resumePosition=positionMs();long d=durationMs();if(d>0)finiteDuration=d;}}
    public void playVod(Channel stream,long position){
        playVod(stream,position,null);
    }

    public void playVod(Channel stream,long position,StreamResolver resolver){playVod(stream,position,resolver,null);}
    public void playVod(Channel stream,long position,StreamResolver resolver,ParentalPolicy.Target target){playVod(stream,position,resolver,target,true);}
    public void playVod(Channel stream,long position,StreamResolver resolver,ParentalPolicy.Target target,boolean autoplay){begin(stream,autoplay,null,resolver,true,position,0,null,false,target);}

    private int attempts;
    private long generation, sourceSequence;
    private String expectedMediaId="";
    private long tuneStarted=-1,attemptStarted=-1,firstFrameMs=-1,tuneFirstFrameMs=-1;
    private long droppedFrames,audioUnderruns;
    private String videoDecoder="",audioDecoder="";
    private TransferStats transferStats;
    private Runnable pendingRetry;
    private final Runnable watchdog=new Runnable(){
        @Override public void run(){
            if(released)return;
            if(player!=null&&wantPlay&&pendingRetry==null&&isCurrentSource(player)){
                ProgressWatchdog.Mode mode;
                if(state==State.CONNECTING||state==State.BUFFERING)mode=ProgressWatchdog.Mode.WAITING;
                else if(state==State.PLAYING&&player.isPlaying())mode=ProgressWatchdog.Mode.PLAYING;
                else mode=ProgressWatchdog.Mode.INACTIVE;
                ProgressWatchdog.Decision decision=monitor.sample(SystemClock.elapsedRealtime(),mode,player.getCurrentPosition());
                if(decision==ProgressWatchdog.Decision.RECOVER)scheduleRetry();
                else if(decision==ProgressWatchdog.Decision.STABLE)attempts=0;
            }else monitor.reset();
            handler.postDelayed(this,1000);
        }
    };
    public PlaybackController(Context context,PlayerView view,PlaybackSettings settings,Listener listener) {this(context,view,settings,listener,null);}
    public PlaybackController(Context context,PlayerView view,PlaybackSettings settings,Listener listener,app.lunatv.player.data.MultiviewSettings.Quality paneLimits) {
        this(context,view,settings,listener,paneLimits,app.lunatv.player.data.AppServices.get(context).parental,app.lunatv.player.data.AppServices.get(context).parentalAccess);
    }
    PlaybackController(Context context,PlayerView view,PlaybackSettings settings,Listener listener,app.lunatv.player.data.MultiviewSettings.Quality paneLimits,app.lunatv.player.data.ParentalService parental,app.lunatv.player.ui.ParentalAccess access){
        this.paneLimits=paneLimits;this.parental=parental;this.parentalAccess=access;
        parentalChanged=()->handler.post(()->{if(!released&&!canPlay()&&state!=State.LOCKED){generation++;lockVideo();}});parental.listen(parentalChanged);
        this.context=context;this.view=view;this.profile=settings.bufferProfile();this.listener=listener;
        audioOutput=settings.audioOutput();audioLanguage=settings.audioLanguage();subtitleLanguage=settings.subtitleLanguage();
        view.setUseController(false);view.setKeepContentOnPlayerReset(false);
        handler.postDelayed(watchdog,1000);
    }
    public void play(Channel channel){play(channel,true);}
    public void play(Channel channel,boolean autoplay){play(channel,autoplay,null,null);}
    public void play(Channel channel,boolean autoplay,String stableKey,StreamResolver resolver){play(channel,autoplay,stableKey,resolver,null);}
    public void play(Channel channel,boolean autoplay,String stableKey,StreamResolver resolver,ParentalPolicy.Target target){begin(channel,autoplay,stableKey,resolver,false,0,0,null,false,target);}
    public void playArchive(Channel stream,long position,long duration,StreamResolver resolver){playArchive(stream,position,duration,resolver,null);}
    public void playArchive(Channel stream,long position,long duration,StreamResolver resolver,ParentalPolicy.Target target){playArchive(stream,position,duration,resolver,target,true);}
    public void playArchive(Channel stream,long position,long duration,StreamResolver resolver,ParentalPolicy.Target target,boolean autoplay){if(duration<=0)throw new IllegalArgumentException("Invalid archive duration");begin(stream,autoplay,null,resolver,true,position,duration,null,false,target);}
    /** Caller owns the retained range and releases it after switching away. */
    public void playTimeshift(TimeshiftPlayback playback,long position){playTimeshift(playback,position,true);}
    public void playTimeshift(TimeshiftPlayback playback,long position,boolean autoplay){playTimeshift(playback,position,autoplay,null);}
    public void playTimeshift(TimeshiftPlayback playback,long position,boolean autoplay,ParentalPolicy.Target target){begin(new Channel("TimeShift",playback.uri().toString(),"","",""),autoplay,null,null,true,position,playback.durationMs,playback.factory(),false,target);}
    public void holdTimeshift(TimeshiftPlayback playback,long position){holdTimeshift(playback,position,null);}
    public void holdTimeshift(TimeshiftPlayback playback,long position,ParentalPolicy.Target target){begin(new Channel("TimeShift",playback.uri().toString(),"","",""),false,null,null,true,position,playback.durationMs,playback.factory(),true,target);}
    public void playRecording(app.lunatv.player.recording.DvrPlayback recording,String title,long position,boolean autoplay){playRecording(recording,title,position,autoplay,null);}
    public void playRecording(app.lunatv.player.recording.DvrPlayback recording,String title,long position,boolean autoplay,ParentalPolicy.Target target){begin(new Channel(title,recording.uri().toString(),"","",""),autoplay,null,null,true,position,0,recording.factory(),false,target);}
    private void begin(Channel channel,boolean autoplay,String stableKey,StreamResolver resolver,boolean finite,long position,long clipDuration,DataSource.Factory localSource,boolean hold,ParentalPolicy.Target target){
        if(released)return;
        withdrawParental();
        // A new request must never capture the previous media position while waiting for PIN.
        expectedMediaId="";this.parentalTarget=target;
        this.localSource=localSource;heldSource=hold;
        this.finite=finite;this.clipDuration=clipDuration;resumePosition=clipDuration>0?Math.max(0,Math.min(position,clipDuration)):Math.max(0,position);finiteDuration=clipDuration;
        cancelRetry();cancelResolution();generation++;this.channel=channel;this.resolver=resolver;
        this.adaptiveKey=stableKey!=null?stableKey:channel==null?"":channel.url;attempts=0;wantPlay=autoplay;
        tuneStarted=SystemClock.elapsedRealtime();tuneFirstFrameMs=-1;
        if(heldSource){cancelResolution();disposePlayer();if(canPlay())emit(State.PAUSED);else lockVideo();}else start(true);
    }
    public void setProfile(BufferProfile next) {
        if(released||profile==next)return;
        capturePosition();profile=next;
        // Selecting AUTO with the same effective buffer must not interrupt a working stream.
        if(player!=null&&isCurrentSource(player)&&installedProfile==effectiveProfile()&&
            player.getPlayerError()==null&&pendingRetry==null&&state!=State.ERROR)return;
        cancelRetry();generation++;attempts=0;
        if(channel!=null&&!heldSource)start(false);
    }
    public void setAudioOutput(AudioOutputMode next){
        if(released||audioOutput==next)return;
        capturePosition();audioOutput=next;cancelRetry();generation++;attempts=0;
        if(channel!=null&&!heldSource)start(true);
    }
    /** Pane-local audio ownership; never edits shared language/output preferences. */
    public void setAudioActive(boolean active){
        if(released||audioActive==active)return;audioActive=active;if(player==null)return;
        player.setVolume(active?1f:0f);
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),active);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,!active).build());
    }
    public AudioOutputMode audioOutput(){return audioOutput;}
    public void setAudioLanguage(TrackLanguage next){
        audioLanguage=next==TrackLanguage.OFF?TrackLanguage.AUTO:next;
        if(player!=null)player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,!audioActive)
            .setPreferredAudioLanguages(audioLanguage.tags()).build());
    }
    public void setSubtitleLanguage(TrackLanguage next){
        subtitleLanguage=next;
        if(player!=null)player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,next==TrackLanguage.OFF)
            .setPreferredTextLanguages(next.tags()).build());
    }
    private void applyTrackPreferences(ExoPlayer target){
        target.setTrackSelectionParameters(target.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,!audioActive).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,subtitleLanguage==TrackLanguage.OFF)
            .setPreferredAudioLanguages(audioLanguage.tags()).setPreferredTextLanguages(subtitleLanguage.tags()).build());
    }
    public BufferProfile profile(){return profile;}
    public BufferProfile effectiveProfile(){
        return profile==BufferProfile.AUTO?adaptive.profile(adaptiveKey):profile;
    }
    public BufferProfile activeProfile(){return installedProfile==null?effectiveProfile():installedProfile;}
    public State state(){return state;}
    public boolean wantsPlayback(){return wantPlay;}
    private ExoPlayer ensurePlayer() {
        BufferProfile target=effectiveProfile();
        if(player!=null&&installedProfile==target&&installedAudioOutput==audioOutput)return player;
        disposePlayer();
        installedProfile=target;installedAudioOutput=audioOutput;
        DefaultLoadControl.Builder loadBuilder=new DefaultLoadControl.Builder();
        if(paneLimits==null)loadBuilder.setBufferDurationsMs(target.minMs,target.maxMs,target.startMs,target.rebufferMs).setPrioritizeTimeOverSizeThresholds(true);
        else{int min=Math.min(4000,target.minMs);loadBuilder.setBufferDurationsMs(min,Math.min(15000,target.maxMs),Math.min(min,target.startMs),Math.min(min,target.rebufferMs)).setTargetBufferBytes(16*1024*1024).setPrioritizeTimeOverSizeThresholds(false);}
        ExoPlayer.Builder playerBuilder=new ExoPlayer.Builder(context,new IptvRenderersFactory(context,audioOutput).setEnableDecoderFallback(true)).setLoadControl(loadBuilder.build()).setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF);
        if(paneLimits!=null){androidx.media3.exoplayer.trackselection.DefaultTrackSelector selector=new androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context);selector.setParameters(selector.buildUponParameters().setMaxVideoSize(paneLimits.width,paneLimits.height).setMaxVideoBitrate(paneLimits.bitrate).setExceedVideoConstraintsIfNecessary(false).setExceedRendererCapabilitiesIfNecessary(false));playerBuilder.setTrackSelector(selector);}
        ExoPlayer current=playerBuilder.build();
        player=current;
        current.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),audioActive);
        current.setVolume(audioActive?1f:0f);
        applyTrackPreferences(current);
        current.addListener(new Player.Listener(){
            @Override public void onEvents(Player callbackPlayer,Player.Events events){
                // Read a coherent snapshot rather than applying delayed per-event state values.
                if(player!=current||released||changing||pendingRetry!=null||!isCurrentSource(current))return;
                PlaybackException error=current.getPlayerError();
                if(error!=null){
                    handleError(error);
                    return;
                }
                if(paneLimits!=null&&current.getPlaybackState()==Player.STATE_READY&&!current.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO)){failSource();return;}
                syncState(current);
            }
        });
        current.addAnalyticsListener(new AnalyticsListener(){
            private boolean matches(EventTime event){
                return player==current&&!released&&!expectedMediaId.isEmpty()&&
                    event.windowIndex>=0&&event.windowIndex<event.timeline.getWindowCount()&&
                    expectedMediaId.equals(event.timeline.getWindow(event.windowIndex,new Timeline.Window()).mediaItem.mediaId);
            }
            @Override public void onVideoSizeChanged(EventTime event,androidx.media3.common.VideoSize size){
                if(paneLimits!=null&&matches(event)&&!changing&&(size.width>paneLimits.width||size.height>paneLimits.height))failSource();
            }
            @Override public void onRenderedFirstFrame(EventTime event,Object output,long renderTimeMs){
                if(!matches(event)||attemptStarted<0||renderTimeMs<attemptStarted)return;
                if(firstFrameMs<0)firstFrameMs=renderTimeMs-attemptStarted;
                if(tuneFirstFrameMs<0&&tuneStarted>=0)tuneFirstFrameMs=renderTimeMs-tuneStarted;
            }
            @Override public void onVideoDecoderInitialized(EventTime event,String name,long ts,long duration){
                if(matches(event))videoDecoder=name;
            }
            @Override public void onAudioDecoderInitialized(EventTime event,String name,long ts,long duration){
                if(matches(event))audioDecoder=name;
            }
            @Override public void onVideoDecoderReleased(EventTime event,String name){
                if(matches(event)&&videoDecoder.equals(name))videoDecoder="";
            }
            @Override public void onAudioDecoderReleased(EventTime event,String name){
                if(matches(event)&&audioDecoder.equals(name))audioDecoder="";
            }
            @Override public void onDroppedVideoFrames(EventTime event,int count,long elapsedMs){
                if(matches(event)&&count>0)droppedFrames+=count;
            }
            @Override public void onAudioUnderrun(EventTime event,int size,long sizeMs,long elapsedMs){
                if(matches(event))audioUnderruns++;
            }
        });
        view.setPlayer(current);
        return current;
    }
    static MediaItem mediaItem(String id,String url,long duration){
        MediaItem.Builder media=new MediaItem.Builder().setMediaId(id).setUri(url);
        if(duration>0)media.setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder().setEndPositionMs(duration).build());
        return media.build();
    }
    private boolean isCurrentSource(Player current){
        MediaItem item=current.getCurrentMediaItem();
        return item!=null&&!expectedMediaId.isEmpty()&&expectedMediaId.equals(item.mediaId);
    }
    private void withdrawParental(){if(context instanceof android.app.Activity)parentalAccess.withdraw((android.app.Activity)context,this);}
    private boolean canPlay(){return !parental.protects(parentalTarget)||context instanceof android.app.Activity&&parentalAccess.allowed((android.app.Activity)context);}
    private void lockVideo(){capturePosition();cancelRetry();cancelResolution();disposePlayer();emit(State.LOCKED);}
    private void start(boolean resetTrackOverrides) {
        if(!parental.ready()){long ticket=generation;parentalAccess.execute(()->{parental.initialize();handler.post(()->{if(!released&&generation==ticket)start(resetTrackOverrides);});});return;}
        if(!canPlay()){long ticket=generation;lockVideo();if(context instanceof android.app.Activity)parentalAccess.request((android.app.Activity)context,this,()->{if(!released&&generation==ticket&&canPlay())start(resetTrackOverrides);},()->{if(!released&&generation==ticket){wantPlay=false;emit(State.LOCKED);}});return;}
        if(heldSource){wantPlay=false;emit(State.PAUSED);return;}
        cancelResolution();
        monitor.reset();rebufferStarted=-1;playedSource=false;
        attemptStarted=SystemClock.elapsedRealtime();firstFrameMs=-1;
        droppedFrames=0;audioUnderruns=0;videoDecoder="";audioDecoder="";transferStats=null;
        if(channel==null){failSource();return;}
        if(resolver==null){startResolved(channel,resetTrackOverrides);return;}
        stopSource(false);
        final long ticket=resolutionGate.next();
        final StreamResolver request=resolver;
        emit(wantPlay?State.CONNECTING:State.PAUSED);
        resolving=resolverWorker.submit(()->{
            Channel result=null;boolean retry=false;
            try{result=request.resolve();}
            catch(SourceException ex){retry=EpgUpdatePolicy.retryable(ex);}
            catch(RuntimeException ignored){}
            final Channel ready=result;final boolean transientError=retry;
            handler.post(()->{
                if(released||!resolutionGate.current(ticket))return;
                resolving=null;
                if(ready!=null)startResolved(ready,resetTrackOverrides);
                else if(wantPlay&&transientError)scheduleRetry();else failSource();
            });
        });
    }
    private void startResolved(Channel stream,boolean resetTrackOverrides){
        if(parentalTarget!=null&&(parentalTarget.kind==ParentalPolicy.Kind.MOVIE||parentalTarget.kind==ParentalPolicy.Kind.SERIES)&&stream.attributes.containsKey("lunatv_vod_age")){int age=-1;try{age=Integer.parseInt(stream.attributes.get("lunatv_vod_age"));}catch(RuntimeException invalid){}parentalTarget=parentalTarget.age(age);}
        if(!canPlay()){start(resetTrackOverrides);return;}
        if(stream.url==null||stream.url.isEmpty()){failSource();return;}
        ExoPlayer current;
        try{current=ensurePlayer();}catch(RuntimeException unavailable){disposePlayer();failSource();return;}
        TransferStats stats=new TransferStats(attemptStarted);
        transferStats=stats;
        // Never mutate a shared HTTP factory: each channel/attempt owns its request headers.
        changing=true;
        try{
        DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory()
            .setUserAgent("LunaTV").setConnectTimeoutMs(10000).setReadTimeoutMs(15000)
            .setDefaultRequestProperties(stream.headers).setTransferListener(new TransferListener(){
                @Override public void onTransferInitializing(DataSource source,DataSpec spec,boolean network){}
                @Override public void onTransferStart(DataSource source,DataSpec spec,boolean network){}
                @Override public void onTransferEnd(DataSource source,DataSpec spec,boolean network){}
                @Override public void onBytesTransferred(DataSource source,DataSpec spec,boolean network,int bytes){
                    if(network)stats.add(SystemClock.elapsedRealtime(),bytes);
                }
            });
        expectedMediaId=(finite?"vod-":"live-")+(++sourceSequence);
        MediaItem item=mediaItem(expectedMediaId,stream.url,clipDuration);
            if(resetTrackOverrides)applyTrackPreferences(current);
            DataSource.Factory delegate=localSource!=null?localSource:http;Object owner=context instanceof android.app.Activity?parentalAccess.token((android.app.Activity)context):null;
            ParentalPolicy.Target target=parentalTarget;DataSource.Factory guarded=()->new ParentalDataSource(delegate.createDataSource(),parental,owner,target);
            current.setMediaSource(new DefaultMediaSourceFactory(guarded).createMediaSource(item),finite?resumePosition:C.TIME_UNSET);
            current.setPlayWhenReady(wantPlay);
            emit(wantPlay?State.CONNECTING:State.PAUSED);
            current.prepare();
            if(canPlay()&&!finite&&localSource==null&&liveStreamListener!=null)liveStreamListener.accept(stream);
        }catch(RuntimeException invalidSource){
            failSource();return;
        }finally{changing=false;}
        if(isCurrentSource(current)){
            PlaybackException error=current.getPlayerError();
            if(error!=null)handleError(error);else syncState(current);
        }
    }
    private void syncState(ExoPlayer current){
        if(finite&&current.getPlaybackState()==Player.STATE_ENDED){wantPlay=false;if(current.getPlayWhenReady())current.pause();capturePosition();emit(State.ENDED);return;}
        if(!wantPlay){emit(State.PAUSED);return;}
        switch(current.getPlaybackState()){
            case Player.STATE_BUFFERING:emit(State.BUFFERING);break;
            case Player.STATE_READY:
                emit(current.isPlaying()?State.PLAYING:State.PAUSED);break;
            case Player.STATE_ENDED:scheduleRetry();break;
            default:break;
        }
    }
    private void handleError(PlaybackException error){
        if(wantPlay&&retryable(error))scheduleRetry();else failSource();
    }
    private void failSource(){
        cancelRetry();cancelResolution();wantPlay=false;stopSource();if(paneLimits!=null)disposePlayer();emit(State.ERROR);
    }
    private boolean retryable(PlaybackException e){
        for(Throwable cause=e;cause!=null;cause=cause.getCause()){
            if(cause instanceof HttpDataSource.InvalidResponseCodeException){
                int code=((HttpDataSource.InvalidResponseCodeException)cause).responseCode;
                return RetryPolicy.retryHttpStatus(code)||(resolver!=null&&(code==401||code==403||code==404||code==410));
            }
        }
        int code=e.errorCode;
        return code==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED||
            code==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT||
            code==PlaybackException.ERROR_CODE_IO_UNSPECIFIED||
            code==PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW;
    }
    private void scheduleRetry(){
        if(released||!wantPlay||pendingRetry!=null)return;
        long delay=RetryPolicy.delayMs(attempts);
        if(delay<0){failSource();return;}
        attempts++;
        if(profile==BufferProfile.AUTO&&channel!=null){
            // Count recovery as one incident, not again when the next source starts.
            adaptive.incident(adaptiveKey);
        }
        final long scheduledGeneration=generation;
        pendingRetry=new Runnable(){@Override public void run(){
            // A cancelled or superseded callback must not consume a newer scheduled retry.
            if(pendingRetry!=this)return;
            pendingRetry=null;
            if(!released&&wantPlay&&generation==scheduledGeneration)start(false);
        }};
        Runnable retry=pendingRetry;
        stopSource();emit(State.RETRYING);
        if(pendingRetry==retry)handler.postDelayed(retry,delay);
    }
    private void stopSource(){stopSource(true);}
    private void stopSource(boolean preservePosition){
        if(preservePosition)capturePosition();
        expectedMediaId="";monitor.reset();
        if(player!=null){
            changing=true;
            try{player.stop();player.clearMediaItems();}finally{changing=false;}
        }
    }
    private void emit(State next){
        if(state==next)return;
        long now=SystemClock.elapsedRealtime();
        if(next==State.BUFFERING&&playedSource&&wantPlay)rebufferStarted=now;
        if(next==State.PLAYING){
            if(rebufferStarted>=0&&now-rebufferStarted>=2000&&profile==BufferProfile.AUTO&&channel!=null)
                adaptive.incident(adaptiveKey);
            rebufferStarted=-1;playedSource=true;
        }else if(next!=State.BUFFERING)rebufferStarted=-1;
        state=next;listener.changed(next,attempts);
    }
    public void retry(){
        if(channel!=null&&!released&&(!heldSource||state==State.LOCKED)){
            capturePosition();cancelRetry();generation++;attempts=0;wantPlay=true;start(false);
        }
    }
    /** Explicit finite restart, including ERROR/LOCKED where the current timeline cannot seek. */
    public void restart(){
        if(released||channel==null||!finite||heldSource)return;
        capturePosition();withdrawParental();cancelRetry();generation++;attempts=0;wantPlay=true;resumePosition=0;
        // lockVideo must not capture the previous position while the new zero start awaits a PIN.
        expectedMediaId="";start(false);
    }
    public void togglePause(){if(state==State.ERROR||state==State.LOCKED)retry();else setPaused(wantPlay);}
    public void setPaused(boolean pause){
        if(released||channel==null)return;
        if(!pause&&state==State.LOCKED){retry();return;}
        if(heldSource)return;
        if(pause&&state==State.ERROR)return;
        if(pause&&state==State.LOCKED){wantPlay=false;return;}
        if(pause){
            wantPlay=false;cancelRetry();monitor.reset();
            if(player!=null)player.pause();emit(State.PAUSED);
        }else{
            if(state==State.ERROR||state==State.LOCKED){retry();return;}
            if(wantPlay)return;
            wantPlay=true;
            if(finite&&(state==State.ENDED||(player!=null&&isCurrentSource(player)&&player.getPlaybackState()==Player.STATE_ENDED))){resumePosition=0;start(false);return;}
            if(resolving!=null){emit(State.CONNECTING);return;}
            if(player!=null&&isCurrentSource(player)&&player.getPlaybackState()!=Player.STATE_IDLE){
                player.play();syncState(player);
            }else{
                // Explicit resume after cancelling recovery starts a fresh retry budget.
                attempts=0;start(false);
            }
        }
    }
    public static final class Snapshot {
        public final int width,height,bitrate,attempts;
        public final float frameRate;
        public final long bufferedMs;
        public final String codec;
        Snapshot(int width,int height,float frameRate,int bitrate,long bufferedMs,String codec,int attempts){
            this.width=width;this.height=height;this.frameRate=frameRate;this.bitrate=bitrate;
            this.bufferedMs=bufferedMs;this.codec=codec;this.attempts=attempts;
        }
    }
    public Snapshot snapshot(){
        if(player==null||!isCurrentSource(player))return new Snapshot(-1,-1,-1,-1,0,"",attempts);
        Format format=player.getVideoFormat();
        return new Snapshot(player.getVideoSize().width,player.getVideoSize().height,
            format==null?-1:format.frameRate,format==null?-1:format.bitrate,
            player.getTotalBufferedDuration(),format==null||format.codecs==null?"":format.codecs,attempts);
    }
    public static final class Diagnostics {
        public final long networkBps,bytes,firstFrameMs,tuneFirstFrameMs,droppedFrames,audioUnderruns;
        public final String videoDecoder,audioDecoder,audioCodec,audioLanguage;
        public final int sampleRate,channels;
        Diagnostics(long networkBps,long bytes,long firstFrameMs,long tuneFirstFrameMs,long droppedFrames,
            long audioUnderruns,String videoDecoder,String audioDecoder,String audioCodec,String audioLanguage,int sampleRate,int channels){
            this.networkBps=networkBps;this.bytes=bytes;this.firstFrameMs=firstFrameMs;this.tuneFirstFrameMs=tuneFirstFrameMs;
            this.droppedFrames=droppedFrames;this.audioUnderruns=audioUnderruns;this.videoDecoder=videoDecoder;
            this.audioDecoder=audioDecoder;this.audioCodec=audioCodec;this.audioLanguage=audioLanguage;
            this.sampleRate=sampleRate;this.channels=channels;
        }
    }
    private static String value(String s){return s==null?"":s;}
    public Diagnostics diagnostics(){
        boolean current=player!=null&&isCurrentSource(player);
        Format audio=current?player.getAudioFormat():null;
        TransferStats.Reading network=transferStats==null?new TransferStats.Reading(-1,0):transferStats.read(SystemClock.elapsedRealtime());
        return new Diagnostics(network.bitsPerSecond,network.totalBytes,firstFrameMs,tuneFirstFrameMs,
            droppedFrames,audioUnderruns,current?videoDecoder:"",current?audioDecoder:"",
            audio==null?"":value(audio.codecs!=null?audio.codecs:audio.sampleMimeType),
            audio==null?"":value(audio.language),audio==null?-1:audio.sampleRate,audio==null?-1:audio.channelCount);
    }
    public List<Track> tracks(int type){
        List<Track> out=new ArrayList<>();if(player==null||!isCurrentSource(player))return out;
        for(Tracks.Group g:player.getCurrentTracks().getGroups()){
            if(g.getType()!=type)continue;
            for(int i=0;i<g.length;i++){
                if(!g.isTrackSupported(i))continue;
                Format f=g.getTrackFormat(i);
                String label=f.label!=null?f.label:f.language!=null?f.language:"";
                if(f.codecs!=null&&!f.codecs.isEmpty())label+=(label.isEmpty()?"":" · ")+f.codecs;
                if(label.isEmpty())label=String.valueOf(out.size()+1);
                out.add(new Track(g,i,label,expectedMediaId));
            }
        }
        return out;
    }
    public void select(int type,Track track){
        if(player==null||!isCurrentSource(player))return;
        if(track!=null){
            if(!SourceSelection.isCurrent(expectedMediaId,track.sourceId)||track.group.getType()!=type)return;
            boolean available=false;
            for(Tracks.Group g:player.getCurrentTracks().getGroups()){
                if(g.getType()==type&&g.getMediaTrackGroup().equals(track.group.getMediaTrackGroup())&&
                    track.index>=0&&track.index<g.length&&g.isTrackSupported(track.index)){available=true;break;}
            }
            if(!available)return;
        }
        androidx.media3.common.TrackSelectionParameters.Builder b=player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(type).setTrackTypeDisabled(type,track==null);
        if(track!=null)b.setOverrideForType(new TrackSelectionOverride(track.group.getMediaTrackGroup(),track.index));
        player.setTrackSelectionParameters(b.build());
    }
    public void autoAudio(){
        if(player!=null&&isCurrentSource(player))player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,!audioActive)
            .setPreferredAudioLanguages(audioLanguage.tags()).build());
    }
    public String sourceId(){return expectedMediaId;}
    private void cancelResolution(){resolutionGate.invalidate();if(resolving!=null){resolving.cancel(true);resolving=null;}}
    private void cancelRetry(){if(pendingRetry!=null){handler.removeCallbacks(pendingRetry);pendingRetry=null;}}
    private void disposePlayer(){
        ExoPlayer old=player;player=null;installedProfile=null;installedAudioOutput=null;expectedMediaId="";view.setPlayer(null);monitor.reset();
        if(old!=null)old.release();
    }
    /** Foreground ended: cancel resolution/recovery and release decoders, retaining finite position. */
    public void suspend(){
        if(released)return;
        withdrawParental();capturePosition();generation++;wantPlay=false;cancelRetry();cancelResolution();disposePlayer();emit(State.PAUSED);
    }
    public void release(){withdrawParental();parental.unlisten(parentalChanged);released=true;generation++;cancelRetry();cancelResolution();resolverWorker.shutdownNow();handler.removeCallbacks(watchdog);disposePlayer();}
}
