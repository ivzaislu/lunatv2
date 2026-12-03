package app.lunatv.player.data;

import android.content.SharedPreferences;

/** Shared app EPG settings; UI and update coordinator use the same persistent values. */
public final class EpgSettings {
    private final SharedPreferences prefs;
    public EpgSettings(SharedPreferences prefs){this.prefs=prefs;}
    public int intervalHours(){return valid(prefs.getInt("interval_hours",12),0,168,12);}
    public int pastDays(){return valid(prefs.getInt("past_days",7),0,30,7);}
    public int futureDays(){return valid(prefs.getInt("future_days",7),1,30,7);}
    public void setIntervalHours(int value){set("interval_hours",value,0,168);}
    public void setPastDays(int value){set("past_days",value,0,30);}
    public void setFutureDays(int value){set("future_days",value,1,30);}
    private void set(String key,int v,int min,int max){if(v<min||v>max)throw new IllegalArgumentException("Invalid EPG setting");prefs.edit().putInt(key,v).apply();}
    private static int valid(int v,int min,int max,int fallback){return v>=min&&v<=max?v:fallback;}
}
