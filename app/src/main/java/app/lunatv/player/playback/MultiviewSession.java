package app.lunatv.player.playback;
import java.util.Objects;
/** Main-thread session: identifiers only, two panes, one audio owner, no background playback. */
public final class MultiviewSession {
    public static final int COUNT=2;
    public static final class Ref {
        public final String source,key;
        public Ref(String source,String key){if(source==null||source.isEmpty()||key==null||key.isEmpty())throw new IllegalArgumentException();this.source=source;this.key=key;}
        public boolean equals(Object other){return other instanceof Ref&&source.equals(((Ref)other).source)&&key.equals(((Ref)other).key);}
        public int hashCode(){return Objects.hash(source,key);}
    }
    private final Ref[] refs=new Ref[COUNT];private final long[] versions=new long[COUNT];private int selected;private boolean active;
    private void index(int pane){if(pane<0||pane>=COUNT)throw new IllegalArgumentException();}
    public Ref ref(int pane){index(pane);return refs[pane];}
    public int selected(){return selected;}
    public void select(int pane){index(pane);selected=pane;}
    public boolean put(int pane,Ref ref){index(pane);if(ref!=null&&ref.equals(refs[1-pane]))return false;refs[pane]=ref;versions[pane]++;return true;}
    public void invalidate(int pane){index(pane);versions[pane]++;}
    public long version(int pane){index(pane);return versions[pane];}
    public boolean accepts(int pane,long version){index(pane);return active&&refs[pane]!=null&&versions[pane]==version;}
    public boolean audio(int pane){index(pane);return active&&pane==selected&&refs[pane]!=null;}
    public void start(){active=true;for(int i=0;i<COUNT;i++)versions[i]++;}
    public void stop(){active=false;for(int i=0;i<COUNT;i++)versions[i]++;}
}
