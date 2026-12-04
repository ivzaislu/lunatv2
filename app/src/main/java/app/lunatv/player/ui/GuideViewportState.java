package app.lunatv.player.ui;

import java.util.List;

/** One complete EPG viewport response belongs to exactly one pending request. */
final class GuideViewportState {
    private long ticket;
    private int first,count;
    private boolean loading,failed;

    long begin(int first,int count){
        if(first<0||count<0||count>16)throw new IllegalArgumentException("Invalid viewport");
        this.first=first;this.count=count;loading=count>0;failed=false;
        return ++ticket;
    }
    void deactivate(){begin(0,0);}
    boolean accept(long id,int start,List<? extends List<?>> rows){
        if(!loading||id!=ticket||start!=first)return false;
        loading=false;
        failed=rows==null||rows.size()!=count;
        if(!failed)for(List<?> row:rows)if(row==null){failed=true;break;}
        return true;
    }
    boolean loading(){return loading;}
    boolean failed(){return failed;}
}
