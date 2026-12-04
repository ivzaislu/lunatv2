package app.lunatv.player.ui;

import java.util.ArrayList;
import java.util.List;

/** Small, UI-independent page stack with per-page remembered focus. */
final class SettingsStack<T> {
    static final class Entry<T>{
        final T page;int focus;
        Entry(T page,int focus){this.page=page;this.focus=focus;}
    }
    private final List<Entry<T>> entries=new ArrayList<>();
    void open(T page){entries.clear();push(page,0);}
    void push(T page,int focus){entries.add(new Entry<>(page,Math.max(0,focus)));}
    boolean isOpen(){return !entries.isEmpty();}
    Entry<T> current(){return isOpen()?entries.get(entries.size()-1):null;}
    void remember(int focus){if(isOpen())current().focus=Math.max(0,focus);}
    boolean back(){
        if(isOpen())entries.remove(entries.size()-1);
        return isOpen();
    }
    void close(){entries.clear();}
    static int clamp(int focus,int count){return count<=0?-1:Math.max(0,Math.min(focus,count-1));}
}
