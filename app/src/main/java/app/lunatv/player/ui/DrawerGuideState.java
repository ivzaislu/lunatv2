package app.lunatv.player.ui;

import app.lunatv.player.model.EpgProgramme;
import app.lunatv.player.model.StoredChannel;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/** Local calendar pages, independent from playback. A new ticket invalidates every older read. */
final class DrawerGuideState {
    static final class Request {
        final long ticket,from,until;
        final StoredChannel row;
        Request(long ticket,StoredChannel row,long from,long until){this.ticket=ticket;this.row=row;this.from=from;this.until=until;}
    }
    private final TimeZone zone;
    private StoredChannel channel;
    private String identity;
    private int day,past,future;
    private long ticket,from,until;
    private boolean loading,failed;
    private List<EpgProgramme> entries=Collections.emptyList();
    private EpgProgramme selected;
    DrawerGuideState(TimeZone zone){this.zone=zone;}
    Request focus(StoredChannel row,long now,int past,int future,boolean force){
        String key=ChannelNavigation.identity(row);
        if(key==null){clear();return null;}
        this.past=past;this.future=future;
        boolean changed=!key.equals(identity);
        channel=row;identity=key;
        if(changed){day=0;selected=null;}
        int bounded=Math.max(-past,Math.min(future,day));
        boolean moved=bounded!=day;day=bounded;
        long[] range=range(now,day,zone);
        if(!changed&&!force&&!moved&&from==range[0]&&until==range[1])return null;
        return begin(range,!changed&&!moved);
    }
    Request step(int delta,long now){
        if(delta!=-1&&delta!=1)throw new IllegalArgumentException("Invalid day step");
        if(channel==null||day+delta< -past||day+delta>future)return null;
        day+=delta;return begin(range(now,day,zone),false);
    }
    private Request begin(long[] range,boolean preserve){
        from=range[0];until=range[1];loading=true;failed=false;entries=Collections.emptyList();
        if(!preserve)selected=null;
        return new Request(++ticket,channel,from,until);
    }
    static long[] range(long now,int day,TimeZone zone){
        Calendar c=Calendar.getInstance(zone);c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY,0);c.set(Calendar.MINUTE,0);c.set(Calendar.SECOND,0);c.set(Calendar.MILLISECOND,0);
        c.add(Calendar.DATE,day);long from=c.getTimeInMillis();c.add(Calendar.DATE,1);
        return new long[]{from,c.getTimeInMillis()};
    }
    boolean accept(long id,List<EpgProgramme> result,long now){
        if(channel==null||id!=ticket||!loading)return false;
        loading=false;failed=result==null;
        entries=result==null?Collections.emptyList():Collections.unmodifiableList(new ArrayList<>(result));
        EpgProgramme old=selected;selected=null;
        for(EpgProgramme p:entries)if(same(old,p)){selected=p;break;}
        if(selected==null&&!entries.isEmpty()){
            int index=0;
            if(day==0){
                index=entries.size()-1;
                for(int i=0;i<entries.size();i++)if(entries.get(i).endMillis>now){index=i;break;}
            }
            selected=entries.get(index);
        }
        return true;
    }
    static boolean same(EpgProgramme a,EpgProgramme b){
        return a!=null&&b!=null&&a.startMillis==b.startMillis&&a.endMillis==b.endMillis&&
            java.util.Objects.equals(a.channelId,b.channelId)&&java.util.Objects.equals(a.title,b.title);
    }
    void clear(){ticket++;channel=null;identity=null;entries=Collections.emptyList();selected=null;loading=false;failed=false;day=0;from=0;until=0;}
    StoredChannel channel(){return channel;}
    int day(){return day;}
    long from(){return from;}
    boolean previous(){return channel!=null&&day> -past;}
    boolean next(){return channel!=null&&day<future;}
    boolean loading(){return loading;}
    boolean failed(){return failed;}
    List<EpgProgramme> entries(){return entries;}
    EpgProgramme selected(){return selected;}
    void select(EpgProgramme p){selected=p;}
    int selectedIndex(){
        for(int i=0;i<entries.size();i++)if(same(selected,entries.get(i)))return i;
        return -1;
    }
}
