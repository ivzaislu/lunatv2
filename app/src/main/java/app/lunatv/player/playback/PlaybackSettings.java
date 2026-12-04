package app.lunatv.player.playback;

import android.content.SharedPreferences;

/** Single settings store for playback; also usable from the future TV settings screen. */
public final class PlaybackSettings {
    private static final String BUFFER="buffer_profile", PICTURE="picture_mode", AFR="afr_enabled";
    private static final String AUDIO="audio_output", AUDIO_LANG="audio_language", TEXT_LANG="subtitle_language";
    private final SharedPreferences preferences;
    public PlaybackSettings(SharedPreferences preferences,SharedPreferences legacy){
        this.preferences=preferences;
        if(!preferences.contains(BUFFER)&&legacy!=null&&legacy.contains(BUFFER))
            preferences.edit().putString(BUFFER,legacy.getString(BUFFER,"BALANCED")).apply();
    }
    public VodQuality vodQuality(){return decode(VodQuality.class,preferences.getString("vod_quality","AUTO"),VodQuality.AUTO);}
    public void setVodQuality(VodQuality quality){preferences.edit().putString("vod_quality",quality.name()).apply();}
    public BufferProfile bufferProfile(){return decode(BufferProfile.class,preferences.getString(BUFFER,"BALANCED"),BufferProfile.BALANCED);}
    public PictureMode pictureMode(){return decode(PictureMode.class,preferences.getString(PICTURE,"FIT"),PictureMode.FIT);}
    public void setBufferProfile(BufferProfile value){preferences.edit().putString(BUFFER,value.name()).apply();}
    public boolean afrEnabled(){return preferences.getBoolean(AFR,false);}
    public void setAfrEnabled(boolean value){preferences.edit().putBoolean(AFR,value).apply();}
    public void setPictureMode(PictureMode value){preferences.edit().putString(PICTURE,value.name()).apply();}
    public AudioOutputMode audioOutput(){return decode(AudioOutputMode.class,preferences.getString(AUDIO,"AUTO"),AudioOutputMode.AUTO);}
    public TrackLanguage audioLanguage(){
        TrackLanguage language=decode(TrackLanguage.class,preferences.getString(AUDIO_LANG,"AUTO"),TrackLanguage.AUTO);
        return language==TrackLanguage.OFF?TrackLanguage.AUTO:language;
    }
    public TrackLanguage subtitleLanguage(){return decode(TrackLanguage.class,preferences.getString(TEXT_LANG,"AUTO"),TrackLanguage.AUTO);}
    public void setAudioOutput(AudioOutputMode value){preferences.edit().putString(AUDIO,value.name()).apply();}
    public void setAudioLanguage(TrackLanguage value){preferences.edit().putString(AUDIO_LANG,(value==TrackLanguage.OFF?TrackLanguage.AUTO:value).name()).apply();}
    public void setSubtitleLanguage(TrackLanguage value){preferences.edit().putString(TEXT_LANG,value.name()).apply();}
    public int osdTimeout(){return OsdPreferences.timeout(preferences.getInt("osd_timeout",5));}
    public void setOsdTimeout(int value){preferences.edit().putInt("osd_timeout",OsdPreferences.timeout(value)).apply();}
    public int osdOpacity(){return OsdPreferences.opacity(preferences.getInt("osd_opacity",95));}
    public void setOsdOpacity(int value){preferences.edit().putInt("osd_opacity",OsdPreferences.opacity(value)).apply();}
    public int osdActions(){return OsdPreferences.actions(preferences.getInt("osd_actions",OsdPreferences.ALL));}
    public void setOsdActions(int value){preferences.edit().putInt("osd_actions",OsdPreferences.actions(value)).apply();}
    public boolean osdOnTune(){return preferences.getBoolean("osd_on_tune",true);}
    public void setOsdOnTune(boolean value){preferences.edit().putBoolean("osd_on_tune",value).apply();}
    static <T extends Enum<T>> T decode(Class<T> type,String value,T fallback){
        if(value==null)return fallback;
        try{return Enum.valueOf(type,value);}catch(IllegalArgumentException ex){return fallback;}
    }
}
