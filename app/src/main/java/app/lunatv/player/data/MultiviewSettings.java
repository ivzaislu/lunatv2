package app.lunatv.player.data;
import android.content.SharedPreferences;
/** Shared opt-in settings; pane limits do not rewrite global PlaybackSettings. */
public final class MultiviewSettings {
    public enum Quality { SMALL(640,360,1000000),HD(1280,720,3000000);
        public final int width,height,bitrate;Quality(int w,int h,int b){width=w;height=h;bitrate=b;}
    }
    private final SharedPreferences preferences;
    public MultiviewSettings(SharedPreferences preferences){this.preferences=preferences;}
    public boolean enabled(){return preferences.getBoolean("enabled",false);}
    public void setEnabled(boolean enabled){preferences.edit().putBoolean("enabled",enabled).apply();}
    public Quality quality(){try{return Quality.valueOf(preferences.getString("quality","SMALL"));}catch(IllegalArgumentException|NullPointerException invalid){return Quality.SMALL;}}
    public void setQuality(Quality quality){preferences.edit().putString("quality",quality.name()).apply();}
}
