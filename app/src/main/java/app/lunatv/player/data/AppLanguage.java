package app.lunatv.player.data;

import java.util.Locale;

public enum AppLanguage {
    SYSTEM(""),RUSSIAN("ru"),GERMAN("de"),ENGLISH("en");
    public final String tag;
    AppLanguage(String tag){this.tag=tag;}
    public static AppLanguage decode(String value){
        for(AppLanguage option:values())if(option.name().equals(value))return option;
        return SYSTEM;
    }
    public Locale locale(){return this==SYSTEM?null:Locale.forLanguageTag(tag);}
}
