package app.lunatv.player.playback;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import app.lunatv.player.model.Channel;
import java.lang.reflect.*;
/** Player state machine only: no media source, network, decoder or audio output. */
public final class FinitePlaybackFixtures {
    public long position,duration;public int playbackState,pauses,plays,seeks;public boolean playWhenReady,seekable=true;public String mediaId="synthetic-finite";
    private static void set(PlaybackController c,String name,Object value)throws Exception{Field f=PlaybackController.class.getDeclaredField(name);f.setAccessible(true);f.set(c,value);}
    public FinitePlaybackFixtures(PlaybackController c,long position,long duration,boolean playing)throws Exception{
        this.position=position;this.duration=duration;playWhenReady=playing;playbackState=Player.STATE_READY;
        ExoPlayer fake=(ExoPlayer)Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),new Class<?>[]{ExoPlayer.class},(proxy,method,args)->{
            switch(method.getName()){
                case "getCurrentMediaItem":return new MediaItem.Builder().setMediaId(mediaId).build();
                case "getCurrentPosition":return this.position;
                case "getDuration":return this.duration;
                case "getPlaybackState":return playbackState;
                case "getPlayWhenReady":return playWhenReady;
                case "isCurrentMediaItemSeekable":return seekable;
                case "isPlaying":return playWhenReady&&playbackState==Player.STATE_READY;
                case "pause":playWhenReady=false;pauses++;return null;
                case "play":playWhenReady=true;plays++;return null;
                case "seekTo":this.position=(Long)args[0];playbackState=Player.STATE_BUFFERING;seeks++;return null;
                case "getVideoFormat":return null;
                case "getVideoSize":return VideoSize.UNKNOWN;
                case "getTotalBufferedDuration":return 0L;
                case "stop":playWhenReady=false;playbackState=Player.STATE_IDLE;return null;
                case "clearMediaItems":mediaId="cleared-fake";return null;
                case "release":return null;
                default:throw new AssertionError("Unexpected finite fake call: "+method.getName());
            }
        });
        set(c,"player",fake);set(c,"expectedMediaId",mediaId);set(c,"finite",true);set(c,"finiteDuration",duration);set(c,"resumePosition",position);set(c,"wantPlay",playing);set(c,"state",playing?PlaybackController.State.PLAYING:PlaybackController.State.PAUSED);set(c,"channel",new Channel("Synthetic","https://invalid.example/movie","","",""));
    }
    public static void sync(PlaybackController c)throws Exception{Field f=PlaybackController.class.getDeclaredField("player");f.setAccessible(true);Method m=PlaybackController.class.getDeclaredMethod("syncState",ExoPlayer.class);m.setAccessible(true);m.invoke(c,f.get(c));}
}
