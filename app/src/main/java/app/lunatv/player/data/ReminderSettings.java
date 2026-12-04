package app.lunatv.player.data;
import android.content.SharedPreferences;
public final class ReminderSettings {
    private final SharedPreferences store;private java.util.function.Consumer<Boolean> changed=value->{};
    public ReminderSettings(SharedPreferences store){this.store=store;}
    public boolean enabled(){return store.getBoolean("enabled",false);}
    public long revision(){return store.getLong("revision",0);}
    public synchronized void setEnabled(boolean enabled){if(enabled!=enabled()){store.edit().putBoolean("enabled",enabled).putLong("revision",revision()+1).apply();changed.accept(enabled);}}
    public void onEnabledChanged(java.util.function.Consumer<Boolean> changed){this.changed=changed;}
    public int minutes(){int value=store.getInt("minutes",5);return value==0||value==1||value==5||value==10?value:5;}
    public void setMinutes(int value){if(value!=0&&value!=1&&value!=5&&value!=10)throw new IllegalArgumentException();store.edit().putInt("minutes",value).apply();}
}
