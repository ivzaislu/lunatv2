package app.lunatv.player.playback;

import android.content.SharedPreferences;

/** Single settings store for playback; also usable from the future TV settings screen. */
public final class PlaybackSettings {
    private static final String BUFFER="buffer_profile", PICTURE="picture_mode", AFR="afr_enabled";
    private final SharedPreferences preferences;
    public PlaybackSettings(SharedPreferences preferences,SharedPreferences legacy){
        this.preferences=preferences;
        if(!preferences.contains(BUFFER)&&legacy!=null&&legacy.contains(BUFFER))
            preferences.edit().putString(BUFFER,legacy.getString(BUFFER,"BALANCED")).apply();
    }
    public BufferProfile bufferProfile(){return decode(BufferProfile.class,preferences.getString(BUFFER,"BALANCED"),BufferProfile.BALANCED);}
    public PictureMode pictureMode(){return decode(PictureMode.class,preferences.getString(PICTURE,"FIT"),PictureMode.FIT);}
    public void setBufferProfile(BufferProfile value){preferences.edit().putString(BUFFER,value.name()).apply();}
    public boolean afrEnabled(){return preferences.getBoolean(AFR,false);}
    public void setAfrEnabled(boolean value){preferences.edit().putBoolean(AFR,value).apply();}
    public void setPictureMode(PictureMode value){preferences.edit().putString(PICTURE,value.name()).apply();}
    static <T extends Enum<T>> T decode(Class<T> type,String value,T fallback){
        if(value==null)return fallback;
        try{return Enum.valueOf(type,value);}catch(IllegalArgumentException ex){return fallback;}
    }
}
