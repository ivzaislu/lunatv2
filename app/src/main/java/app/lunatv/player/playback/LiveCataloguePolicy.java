package app.lunatv.player.playback;

/** Decisions after replacing the visible Live catalogue, independent of player/UI ownership. */
public final class LiveCataloguePolicy {
    private LiveCataloguePolicy() {}
    public enum Change { NONE, LOST, KEEP, RETUNE }
    public enum Focus { DEFER, CHANNELS, GROUPS, ADD_SOURCE }

    public static Change change(boolean hadSelection, boolean hasReplacement, boolean samePlayback, boolean forced) {
        if (!hadSelection) return Change.NONE;
        if (!hasReplacement) return Change.LOST;
        return samePlayback && !forced ? Change.KEEP : Change.RETUNE;
    }

    public static Focus afterLoss(boolean started, boolean settingsOpen, boolean hasRows, boolean hasChannels) {
        if (!started || settingsOpen) return Focus.DEFER;
        return hasRows ? Focus.CHANNELS : hasChannels ? Focus.GROUPS : Focus.ADD_SOURCE;
    }
}
