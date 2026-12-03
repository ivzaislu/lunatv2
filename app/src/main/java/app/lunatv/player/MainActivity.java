package app.lunatv.player;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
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
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private int color(int res) { return getColor(res); }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        database = new ChannelDb(getApplicationContext());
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
        rightPanel.addView(playerView, new LinearLayout.LayoutParams(-1, 0, 3));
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
            selected = c;
            title.setText(c.name);
            if (playback == null) playback = new PlaybackController(this, playerView);
            playback.play(c.url);
        });
        setContentView(root);
        source.requestFocus();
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
        if (!value) channelList.requestFocus();
    }
    @Override public void onBackPressed() {
        if (full) setFull(false); else super.onBackPressed();
    }
    @Override protected void onStop() {
        if (playback != null) { playback.release(); playback = null; }
        super.onStop();
    }
    @Override protected void onDestroy() {
        io.execute(() -> database.close());
        io.shutdown();
        super.onDestroy();
    }
}
