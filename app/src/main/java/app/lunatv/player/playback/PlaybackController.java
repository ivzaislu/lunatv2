package app.lunatv.player.playback;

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
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import app.lunatv.player.model.Channel;
import java.util.ArrayList;
import java.util.List;

@UnstableApi
public final class PlaybackController {
    public enum State { IDLE, CONNECTING, BUFFERING, PLAYING, PAUSED, RETRYING, ERROR }
    public interface Listener { void changed(State state,int attempt); }
    public static final class Track {
        public final Tracks.Group group;
        public final int index;
        public final String label;
        public final boolean selected;
        Track(Tracks.Group group,int index,String label) {
            this.group=group;this.index=index;this.label=label;selected=group.isTrackSelected(index);
        }
    }
    private final Context context;
    private final PlayerView view;
    private final Listener listener;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private BufferProfile profile;
    private Channel channel;
    private State state=State.IDLE;
    private boolean released, wantPlay;
    private int attempts;
    private long stableSince, bufferSince;
    private Runnable pendingRetry;
    private final Runnable watchdog=new Runnable(){
        @Override public void run(){
            if(released)return;
            long now=SystemClock.elapsedRealtime();
            if(state==State.PLAYING&&stableSince!=0&&now-stableSince>=30000)attempts=0;
            if(state==State.BUFFERING||state==State.CONNECTING){
                if(wantPlay&&bufferSince!=0&&now-bufferSince>=25000)scheduleRetry();
            }
            handler.postDelayed(this,1000);
        }
    };
    public PlaybackController(Context context,PlayerView view,BufferProfile profile,Listener listener) {
        this.context=context;this.view=view;this.profile=profile;this.listener=listener;
        view.setUseController(false);view.setKeepContentOnPlayerReset(false);
        handler.postDelayed(watchdog,1000);
    }
    public void play(Channel channel) {
        if(released)return;
        cancelRetry();this.channel=channel;attempts=0;wantPlay=true;start();
    }
    public void setProfile(BufferProfile next) {
        if(profile==next)return;profile=next;
        if(channel!=null){cancelRetry();attempts=0;start();}
    }
    public BufferProfile profile(){return profile;}
    public State state(){return state;}
    private void start() {
        disposePlayer();
        if(channel==null||channel.url.isEmpty()){emit(State.ERROR);return;}
        DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory()
            .setUserAgent("LunaTV").setConnectTimeoutMs(10000).setReadTimeoutMs(15000)
            .setDefaultRequestProperties(channel.headers);
        DefaultLoadControl load=new DefaultLoadControl.Builder()
            .setBufferDurationsMs(profile.minMs,profile.maxMs,profile.startMs,profile.rebufferMs)
            .setPrioritizeTimeOverSizeThresholds(true).build();
        ExoPlayer current=new ExoPlayer.Builder(context,new DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setMediaSourceFactory(new DefaultMediaSourceFactory(http))
            .setLoadControl(load).build();
        player=current;
        current.addListener(new Player.Listener(){
            @Override public void onPlaybackStateChanged(int s){
                if(player!=current||released||pendingRetry!=null)return;
                if(s==Player.STATE_BUFFERING)emit(State.BUFFERING);
                else if(s==Player.STATE_READY)emit(current.isPlaying()?State.PLAYING:State.PAUSED);
                else if(s==Player.STATE_ENDED){if(wantPlay)scheduleRetry();else emit(State.PAUSED);}
            }
            @Override public void onIsPlayingChanged(boolean playing){
                if(player!=current||released||pendingRetry!=null)return;
                if(playing)emit(State.PLAYING);
                else if(current.getPlaybackState()==Player.STATE_READY)emit(State.PAUSED);
            }
            @Override public void onPlayerError(PlaybackException error){
                if(player!=current||released)return;
                if(retryable(error)&&wantPlay)scheduleRetry();else emit(State.ERROR);
            }
        });
        view.setPlayer(current);
        emit(State.CONNECTING);
        current.setMediaItem(MediaItem.fromUri(channel.url));
        current.setPlayWhenReady(wantPlay);
        current.prepare();
    }
    private static boolean retryable(PlaybackException e){
        for(Throwable cause=e;cause!=null;cause=cause.getCause()){
            if(cause instanceof HttpDataSource.InvalidResponseCodeException)
                return RetryPolicy.retryHttpStatus(((HttpDataSource.InvalidResponseCodeException)cause).responseCode);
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
        if(delay<0){disposePlayer();emit(State.ERROR);return;}
        attempts++;disposePlayer();emit(State.RETRYING);
        pendingRetry=()->{pendingRetry=null;if(!released&&wantPlay)start();};
        handler.postDelayed(pendingRetry,delay);
    }
    private void emit(State next){
        if(state==next)return;
        boolean waiting=next==State.CONNECTING||next==State.BUFFERING;
        if(waiting&&state!=State.CONNECTING&&state!=State.BUFFERING)bufferSince=SystemClock.elapsedRealtime();
        if(!waiting)bufferSince=0;
        stableSince=next==State.PLAYING?SystemClock.elapsedRealtime():0;
        state=next;listener.changed(next,attempts);
    }
    public void retry(){if(channel!=null&&!released){cancelRetry();attempts=0;wantPlay=true;start();}}
    public void togglePause(){
        if(released||channel==null)return;
        if(state==State.ERROR){retry();return;}
        wantPlay=!wantPlay;
        if(!wantPlay){cancelRetry();if(player!=null)player.pause();emit(State.PAUSED);}
        else if(player!=null){player.play();if(player.getPlaybackState()==Player.STATE_BUFFERING)emit(State.BUFFERING);}
        else start();
    }
    public List<Track> tracks(int type){
        List<Track> out=new ArrayList<>();if(player==null)return out;
        for(Tracks.Group g:player.getCurrentTracks().getGroups()){
            if(g.getType()!=type)continue;
            for(int i=0;i<g.length;i++){
                if(!g.isTrackSupported(i))continue;
                Format f=g.getTrackFormat(i);
                String label=f.label!=null?f.label:f.language!=null?f.language:"";
                if(f.codecs!=null&&!f.codecs.isEmpty())label+=(label.isEmpty()?"":" · ")+f.codecs;
                if(label.isEmpty())label=String.valueOf(out.size()+1);
                out.add(new Track(g,i,label));
            }
        }
        return out;
    }
    public void select(int type,Track track){
        if(player==null)return;
        androidx.media3.common.TrackSelectionParameters.Builder b=player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(type).setTrackTypeDisabled(type,track==null);
        if(track!=null)b.setOverrideForType(new TrackSelectionOverride(track.group.getMediaTrackGroup(),track.index));
        player.setTrackSelectionParameters(b.build());
    }
    public void autoAudio(){
        if(player!=null)player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,false).build());
    }
    private void cancelRetry(){if(pendingRetry!=null){handler.removeCallbacks(pendingRetry);pendingRetry=null;}}
    private void disposePlayer(){
        ExoPlayer old=player;player=null;view.setPlayer(null);
        if(old!=null)old.release();
    }
    public void release(){released=true;cancelRetry();handler.removeCallbacks(watchdog);disposePlayer();}
}
