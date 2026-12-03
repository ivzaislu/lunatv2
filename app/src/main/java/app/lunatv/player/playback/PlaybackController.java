package app.lunatv.player.playback;

import android.content.Context;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

public final class PlaybackController {
    private final ExoPlayer player;
    public PlaybackController(Context context, PlayerView view) {
        player = new ExoPlayer.Builder(context).build();
        view.setPlayer(player);
    }
    public void play(String url) {
        player.setMediaItem(MediaItem.fromUri(url));
        player.prepare();
        player.play();
    }
    public void pause() { player.pause(); }
    public void release() { player.release(); }
}
