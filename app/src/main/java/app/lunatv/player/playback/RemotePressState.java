package app.lunatv.player.playback;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Keeps repeats and key-up tied to the input region that received the first down. */
public final class RemotePressState {
    public enum Owner { GUIDE, GUIDE_GROUPS, GUIDE_HEADER, GUIDE_DETAILS, VIDEO, OSD, DRAWER, SETTINGS }
    private final Set<Integer> handled=new HashSet<>(),blocked=new HashSet<>();
    private final Map<Integer,Owner> owners=new HashMap<>();

    public void beginDown(int key,int repeats,Owner owner){
        if(repeats!=0)return;
        handled.remove(key);blocked.remove(key);owners.remove(key);
        if(owner!=null)owners.put(key,owner);
    }
    public boolean suppressDown(int key,int repeats,Owner owner,boolean guardOrphan){
        if(blocked.contains(key))return true;
        if(repeats<=0)return false;
        Owner original=owners.get(key);
        boolean suppress=original!=null&&original!=owner || original==null&&guardOrphan&&!handled.contains(key);
        if(suppress)blocked.add(key);
        return suppress;
    }
    public boolean release(int key,Owner owner){
        Owner original=owners.remove(key);boolean wasBlocked=blocked.remove(key);
        return handled.remove(key)||wasBlocked||original!=null&&original!=owner;
    }
    public boolean consume(int key){handled.add(key);return true;}
    public boolean handled(int key){return handled.contains(key);}
    public void blockRepeats(int key){blocked.add(key);}
    public void clear(){handled.clear();blocked.clear();owners.clear();}
}
