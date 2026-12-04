package app.lunatv.player.playback;
/** Main-thread explicit live request. Only its fresh catalogue can consume it. No URL or autoplay timer. */
public final class ReminderLaunch {
    public static final class Target {public final String source,key;private Target(String source,String key){this.source=source;this.key=key;}}
    private Target pending;private long version;private boolean loading;
    public void request(String source,String key){cancel();if(source!=null&&!source.isEmpty()&&key!=null&&!key.isEmpty()){pending=new Target(source,key);loading=true;}}
    public boolean pending(){return pending!=null;}
    public Target saved(){return pending;}
    public long beginRead(){loading=true;return ++version;}
    public boolean loaded(long ticket){if(pending==null||ticket!=version)return false;loading=false;return true;}
    public Target ready(){return loading?null:pending;}
    public boolean failed(long ticket){if(pending==null||ticket!=version)return false;cancel();return true;}
    public void cancel(){pending=null;loading=false;version++;}
}
