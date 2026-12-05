package app.lunatv.player.model;

/** Catalog row plus independent local preferences. Source and key remain stable across refresh. */
public final class StoredChannel {
    public final long rowId;
    public final String sourceId,key;
    public final Channel channel;
    public final ChannelPreferences preferences;
    public final IptvSource.Type sourceType;
    public final boolean protectedLoaded;public final String protectedRevision;
    public StoredChannel(long rowId,String sourceId,String key,Channel channel,ChannelPreferences preferences,IptvSource.Type sourceType){
        this(rowId,sourceId,key,channel,preferences,sourceType,true,"");
    }
    public StoredChannel(long rowId,String sourceId,String key,Channel channel,ChannelPreferences preferences,IptvSource.Type sourceType,boolean protectedLoaded,String protectedRevision){
        this.protectedLoaded=protectedLoaded;this.protectedRevision=protectedRevision;this.rowId=rowId;this.sourceId=sourceId;this.key=key;this.channel=channel;this.preferences=preferences;this.sourceType=sourceType;
    }
    /** Display-only edits must not interrupt a live stream. Portal commands are resolved per attempt. */
    public boolean samePlayback(StoredChannel other){
        return protectedLoaded&&other!=null&&other.protectedLoaded&&sourceId.equals(other.sourceId)&&key.equals(other.key)&&sourceType==other.sourceType&&
            java.util.Objects.equals(channel.url,other.channel.url)&&channel.headers.equals(other.channel.headers)&&
            java.util.Objects.equals(channel.attributes.get("stalker_cmd"),other.channel.attributes.get("stalker_cmd"));
    }
    public Channel displayChannel(){
        String name=preferences.customName==null?channel.name:preferences.customName;
        String group=preferences.customGroup==null?channel.group:preferences.customGroup;
        return new Channel(name,channel.url,group,channel.tvgId,channel.logo,channel.providerId,channel.number,
            channel.catchup,channel.catchupSource,channel.catchupDays,channel.headers,channel.attributes);
    }
}
