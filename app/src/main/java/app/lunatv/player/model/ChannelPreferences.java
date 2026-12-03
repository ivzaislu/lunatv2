package app.lunatv.player.model;

/** null name/group means use provider value. Empty group means intentionally ungrouped. */
public final class ChannelPreferences {
    public static final ChannelPreferences DEFAULT=new ChannelPreferences(false,false,null,null,null);
    public final boolean favorite,hidden;
    public final String customName,customGroup;
    public final Integer sortOrder;
    public ChannelPreferences(boolean favorite,boolean hidden,String customName,String customGroup,Integer sortOrder){
        this.favorite=favorite;this.hidden=hidden;this.customName=customName;this.customGroup=customGroup;this.sortOrder=sortOrder;
    }
}
