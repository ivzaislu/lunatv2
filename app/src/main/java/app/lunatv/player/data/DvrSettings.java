package app.lunatv.player.data;
import android.content.SharedPreferences;
/** Shared recording preferences. Runner/UI integration is separate; off by default. */
public final class DvrSettings {
    private final SharedPreferences preferences;
    private java.util.function.Consumer<Boolean> enabledChanged=value->{};
    public void onEnabledChanged(java.util.function.Consumer<Boolean> listener){enabledChanged=listener;}
    public DvrSettings(SharedPreferences preferences){this.preferences=preferences;}
    public boolean enabled(){return preferences.getBoolean("enabled",false);}
    public boolean resume(){return preferences.getBoolean("resume",true);}
    public void setResume(boolean resume){preferences.edit().putBoolean("resume",resume).apply();}
    public long revision(){return preferences.getLong("enabled_revision",0);}
    public synchronized void setEnabled(boolean enabled){if(enabled!=enabled()){preferences.edit().putBoolean("enabled",enabled).putLong("enabled_revision",revision()+1).apply();enabledChanged.accept(enabled);}}
    public int beforeMinutes(){return padding("before");}
    public int afterMinutes(){return padding("after");}
    private int padding(String key){int n=preferences.getInt(key,0);return n>=0&&n<=30?n:0;}
    private void setPadding(String key,int minutes){if(minutes<0||minutes>30)throw new IllegalArgumentException("Invalid recording padding");preferences.edit().putInt(key,minutes).apply();}
    public void setBeforeMinutes(int minutes){setPadding("before",minutes);}
    public void setAfterMinutes(int minutes){setPadding("after",minutes);}
    public int gigabytes(){int n=preferences.getInt("gigabytes",8);return n==4||n==8||n==16||n==32?n:8;}
    public void setGigabytes(int n){if(n!=4&&n!=8&&n!=16&&n!=32)throw new IllegalArgumentException("Invalid recording quota");preferences.edit().putInt("gigabytes",n).apply();}
    public long bytesLimit(){return gigabytes()*1024L*1024*1024;}
    public long freeReserveBytes(){return 256L*1024*1024;}
}
