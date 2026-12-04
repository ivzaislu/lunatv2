package app.lunatv.player.data;

import android.content.SharedPreferences;
import app.lunatv.player.ui.GuideDensity;

/** Shared persistent guide appearance; does not modify any playback settings. */
public final class AppearanceSettings {
    private final SharedPreferences preferences;
    public AppearanceSettings(SharedPreferences preferences){this.preferences=preferences;}
    public GuideDensity density(){return GuideDensity.decode(preferences.getString("guide_density","NORMAL"));}
    public void setDensity(GuideDensity value){
        if(value==null)throw new IllegalArgumentException("Missing guide density");
        preferences.edit().putString("guide_density",value.name()).apply();
    }
    public AppLanguage language(){return AppLanguage.decode(preferences.getString("language","SYSTEM"));}
    public void setLanguage(AppLanguage language){if(language==null)throw new IllegalArgumentException("Missing language");preferences.edit().putString("language",language.name()).apply();}
    public boolean logos(){return preferences.getBoolean("channel_logos",true);}
    public void setLogos(boolean enabled){preferences.edit().putBoolean("channel_logos",enabled).apply();}
    public boolean artwork(){return preferences.getBoolean("programme_artwork",true);}
    public void setArtwork(boolean enabled){preferences.edit().putBoolean("programme_artwork",enabled).apply();}
}
