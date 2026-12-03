package app.lunatv.player.playback;
public enum TrackLanguage {
    AUTO(""), RUSSIAN("ru"), GERMAN("de"), ENGLISH("en"), OFF("");
    private final String tag;
    TrackLanguage(String tag){this.tag=tag;}
    public String[] tags(){return tag.isEmpty()?new String[0]:new String[]{tag};}
}
