package app.lunatv.player.ui;

import app.lunatv.player.model.StoredChannel;
import java.util.List;

/** Session-local drawer navigation; inspecting a group must not change the playing scope. */
final class ChannelDrawerState {
    private final ChannelNavigation navigation;
    private String group=ChannelNavigation.ALL,focus;
    private boolean groups;
    ChannelDrawerState(ChannelNavigation navigation){this.navigation=navigation;}
    void open(){
        group=navigation.playbackGroup();groups=false;focus=ChannelNavigation.identity(navigation.playing());reconcile();
    }
    String group(){return group;}
    boolean showingGroups(){return groups;}
    void showGroups(){groups=true;}
    void chooseGroup(String id){
        if(!navigation.hasGroup(id))return;
        group=id;groups=false;focus=ChannelNavigation.identity(navigation.playing());reconcile();
    }
    List<StoredChannel> rows(){return navigation.inGroup(group);}
    void remember(int index){List<StoredChannel> rows=rows();if(index>=0&&index<rows.size())focus=ChannelNavigation.identity(rows.get(index));}
    int focusedIndex(){
        List<StoredChannel> rows=rows();
        for(int i=0;i<rows.size();i++)if(ChannelNavigation.identity(rows.get(i)).equals(focus))return i;
        return rows.isEmpty()?-1:0;
    }
    int groupIndex(){
        List<ChannelNavigation.Group> options=navigation.groups();
        for(int i=0;i<options.size();i++)if(options.get(i).id.equals(group))return i;
        return 0;
    }
    /** True when a refresh invalidates the previously focused channel or browsing group. */
    boolean reconcile(){
        String previousGroup=group,previousFocus=focus;
        if(!navigation.hasGroup(group)){group=ChannelNavigation.ALL;focus=ChannelNavigation.identity(navigation.playing());}
        int index=focusedIndex();focus=index<0?null:ChannelNavigation.identity(rows().get(index));
        return !previousGroup.equals(group)||!java.util.Objects.equals(previousFocus,focus);
    }
    StoredChannel choose(int index){
        List<StoredChannel> rows=rows();
        if(groups||index<0||index>=rows.size())return null;
        StoredChannel selected=rows.get(index);
        return navigation.selectInGroup(selected,group)?selected:null;
    }
}
