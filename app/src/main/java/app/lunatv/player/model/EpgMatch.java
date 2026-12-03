package app.lunatv.player.model;

/** Feed identity and matching channel ID, plus additive source/channel shift. */
public final class EpgMatch {
    public final String feedId,channelId;
    public final int shiftMinutes;
    public final boolean manual;
    public EpgMatch(String feedId,String channelId,int shiftMinutes,boolean manual){
        this.feedId=feedId;this.channelId=channelId;this.shiftMinutes=shiftMinutes;this.manual=manual;
    }
}
