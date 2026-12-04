package app.lunatv.player.data;
import android.content.SharedPreferences;
public final class CatchupSettings {
    private final SharedPreferences preferences;
    public CatchupSettings(SharedPreferences preferences){this.preferences=preferences;}
    public boolean enabled(){return preferences.getBoolean("enabled",true);}
    public void setEnabled(boolean enabled){preferences.edit().putBoolean("enabled",enabled).apply();}
}
