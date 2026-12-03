package app.lunatv.player.playback;

/** Dialog results and track choices must belong to the still-active source attempt. */
public final class SourceSelection {
    private SourceSelection(){}
    public static boolean isCurrent(String active,String captured){
        return active!=null&&!active.isEmpty()&&active.equals(captured);
    }
}
