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
    private Object renderToken,pageToken;
    /** A visible-page visit, stable across refresh but never revived by Back. */
    Object pageToken(){return pageToken;}
    boolean isCurrentPage(Object token){return token!=null&&token==pageToken&&isOpen();}
    void open(T page){entries.clear();push(page,0);}
    void push(T page,int focus){renderToken=null;pageToken=new Object();entries.add(new Entry<>(page,Math.max(0,focus)));}
    boolean isOpen(){return !entries.isEmpty();}
    Entry<T> current(){return isOpen()?entries.get(entries.size()-1):null;}
    Object beginRender(){renderToken=isOpen()?new Object():null;return renderToken;}
    boolean isCurrentRender(Object token){return token!=null&&token==renderToken&&isOpen();}
    void remember(int focus){if(isOpen())current().focus=Math.max(0,focus);}
    boolean back(){
        renderToken=null;
        if(isOpen())entries.remove(entries.size()-1);
        pageToken=isOpen()?new Object():null;
        return isOpen();
    }
    void close(){renderToken=null;pageToken=null;entries.clear();}
    static int clamp(int focus,int count){return count<=0?-1:Math.max(0,Math.min(focus,count-1));}
}
