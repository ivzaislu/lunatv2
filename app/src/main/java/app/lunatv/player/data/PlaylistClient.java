package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.Playlist;
import java.io.IOException;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.util.concurrent.TimeUnit;

public final class PlaylistClient {
    private final OkHttpClient client = new OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build();
    public List<Channel> load(String url) throws IOException { return loadPlaylist(url).channels; }
    public Playlist loadPlaylist(String url) throws IOException {
        Request request = new Request.Builder().url(url).header("User-Agent", "LunaTV").build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) throw new IOException("HTTP " + response.code());
            return M3uParser.parsePlaylist(body.charStream(),response.request().url().toString());
        }
    }
}
