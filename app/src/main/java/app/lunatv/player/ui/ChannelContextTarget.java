package app.lunatv.player.ui;

import app.lunatv.player.model.StoredChannel;

/** A channel menu owns a stable identity, not a row index or a cached display name. */
public final class ChannelContextTarget {
    public final String source,key;
    public ChannelContextTarget(StoredChannel row){
        if(row==null||row.preferences.hidden)throw new IllegalArgumentException("Channel unavailable");
        source=row.sourceId;key=row.key;
    }
    public boolean matches(StoredChannel row){
        return row!=null&&!row.preferences.hidden&&source.equals(row.sourceId)&&key.equals(row.key);
    }
    public StoredChannel find(Iterable<StoredChannel> rows){
        for(StoredChannel row:rows)if(matches(row))return row;
        return null;
    }
}
