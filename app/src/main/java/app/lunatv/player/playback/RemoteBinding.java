package app.lunatv.player.playback;

/** Only bare fullscreen video keys are configurable. All overlay navigation stays reserved. */
public final class RemoteBinding {
    private RemoteBinding(){}
    public enum Action {NEXT,PREVIOUS,CHANNELS,OSD,GUIDE,SETTINGS,INFO,PAUSE,NONE}
    public enum Key {
        UP(Action.NEXT),DOWN(Action.PREVIOUS),LEFT(Action.CHANNELS),RIGHT(Action.OSD),
        OK(Action.OSD),CHANNEL_UP(Action.NEXT),CHANNEL_DOWN(Action.PREVIOUS),INFO(Action.INFO);
        public final Action defaultAction;
        Key(Action defaultAction){this.defaultAction=defaultAction;}
    }
    public static Action decode(Key key,String value){
        if(key==null)throw new IllegalArgumentException("Unknown remote key");
        for(Action action:Action.values())if(action.name().equals(value))return action;
        return key.defaultAction;
    }
}
