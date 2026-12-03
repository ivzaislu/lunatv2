package app.lunatv.player.model;

/** Catalog row plus independent local preferences. Source and key remain stable across refresh. */
public final class StoredChannel {
    public final long rowId;
    public final String sourceId,key;
    public final Channel channel;
    public final ChannelPreferences preferences;
    public final IptvSource.Type sourceType;
    public StoredChannel(long rowId,String sourceId,String key,Channel channel,ChannelPreferences preferences,IptvSource.Type sourceType){
        this.rowId=rowId;this.sourceId=sourceId;this.key=key;this.channel=channel;this.preferences=preferences;this.sourceType=sourceType;
    }
    public Channel displayChannel(){
        String name=preferences.customName==null?channel.name:preferences.customName;
        String group=preferences.customGroup==null?channel.group:preferences.customGroup;
        return new Channel(name,channel.url,group,channel.tvgId,channel.logo,channel.providerId,channel.number,
            channel.catchup,channel.catchupSource,channel.catchupDays,channel.headers,channel.attributes);
    }
}
