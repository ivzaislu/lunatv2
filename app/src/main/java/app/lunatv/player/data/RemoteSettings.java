package app.lunatv.player.data;

import android.content.SharedPreferences;
import app.lunatv.player.playback.RemoteBinding;

public final class RemoteSettings {
    private final SharedPreferences preferences;
    public RemoteSettings(SharedPreferences preferences){this.preferences=preferences;}
    public RemoteBinding.Action action(RemoteBinding.Key key){return RemoteBinding.decode(key,preferences.getString(key.name(),null));}
    public void setAction(RemoteBinding.Key key,RemoteBinding.Action action){
        if(key==null||action==null)throw new IllegalArgumentException("Invalid remote binding");
        preferences.edit().putString(key.name(),action.name()).apply();
    }
    public void reset(){preferences.edit().clear().apply();}
}
