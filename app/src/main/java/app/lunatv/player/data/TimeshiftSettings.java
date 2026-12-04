package app.lunatv.player.data;
import android.content.SharedPreferences;
import app.lunatv.player.playback.TimeshiftLimits;
/** Shared settings for a future player/TV settings integration; off by default. */
public final class TimeshiftSettings {
    private final SharedPreferences preferences;
    public TimeshiftSettings(SharedPreferences preferences){this.preferences=preferences;}
    public boolean enabled(){return preferences.getBoolean("enabled",false);}
    public void setEnabled(boolean enabled){preferences.edit().putBoolean("enabled",enabled).apply();}
    public int minutes(){int value=preferences.getInt("minutes",30);return value==5||value==15||value==30||value==60?value:30;}
    public int megabytes(){int value=preferences.getInt("megabytes",512);return value==128||value==256||value==512||value==1024?value:512;}
    public void setMinutes(int value){if(value!=5&&value!=15&&value!=30&&value!=60)throw new IllegalArgumentException("Invalid time-shift window");preferences.edit().putInt("minutes",value).apply();}
    public void setMegabytes(int value){if(value!=128&&value!=256&&value!=512&&value!=1024)throw new IllegalArgumentException("Invalid time-shift budget");preferences.edit().putInt("megabytes",value).apply();}
    public TimeshiftLimits limits(){return new TimeshiftLimits(megabytes()*1024L*1024,minutes()*60000L,32L*1024*1024,128L*1024*1024,2048);}
}
