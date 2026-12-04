package app.lunatv.player.playback;

/** Main-thread viewing intent, independent of delayed snapshots and Media3's finite ENDED state. */
public final class TimeshiftNavigation {
    public static final class Request {
        private final long epoch;
        public final long positionMs;
        public final boolean boundary;
        private Request(long epoch,long position,boolean boundary){this.epoch=epoch;positionMs=position;this.boundary=boundary;}
    }
    public static final class Decision {
        public final boolean accepted,startPlayer,play,expired;
        public final long positionMs;
        private Decision(boolean accepted,boolean start,boolean play,boolean expired,long position){this.accepted=accepted;startPlayer=start;this.play=play;this.expired=expired;positionMs=position;}
    }
    private long epoch,start,end,anchor,lastTrimEnd=-1;
    private Request pending;
    private boolean local,play,waiting,expired;
    public boolean pending(){return pending!=null;}
    public boolean local(){return local;}
    public boolean wantsPlayback(){return play;}
    public boolean waiting(){return waiting;}
    public boolean expired(){return expired;}
    public long requestedPosition(){return pending==null?anchor:pending.positionMs;}
    public void reset(){epoch++;pending=null;local=false;play=false;waiting=false;expired=false;start=end=anchor=0;lastTrimEnd=-1;}
    public void setPaused(boolean pause){play=!pause;}
    public Request request(long absolute,boolean autoplay){
        play=autoplay;return begin(Math.max(0,absolute),false);
    }
    public Request refresh(long playerPosition){return begin(pending==null?absolutePosition(playerPosition):pending.positionMs,pending==null?waiting:pending.boundary);}
    private Request begin(long position,boolean boundary){pending=new Request(epoch,position,boundary);return pending;}
    public boolean current(Request request){return request!=null&&request==pending&&request.epoch==epoch;}
    public void failed(Request request){if(current(request)){pending=null;if(request.boundary)lastTrimEnd=-1;}}
    public Decision accept(Request request,long from,long until){
        if(!current(request)||from<0||until<=from)return new Decision(false,false,false,false,0);
        pending=null;local=true;start=from;end=until;
        expired=request.boundary&&request.positionMs<from;
        waiting=request.boundary&&(expired||request.positionMs>=until);
        anchor=waiting?request.positionMs:Math.max(from,Math.min(until-1,request.positionMs));
        return new Decision(true,!waiting,play,expired,waiting?Math.max(0,Math.min(until-from,anchor-from)):anchor-from);
    }
    public void ended(){if(local&&pending==null){waiting=true;anchor=end;}}
    public long absolutePosition(long playerPosition){return waiting?anchor:start+Math.max(0,Math.min(end-start,playerPosition));}
    public long relativePosition(long playerPosition){return Math.max(0,Math.min(end-start,absolutePosition(playerPosition)-start));}
    /** A boundary refresh never clamps forward into a gap or replays the last millisecond. */
    public Request continuation(long bufferedEnd,boolean full){
        if(!local||!waiting||expired||!play||pending!=null)return null;
        if(bufferedEnd>anchor||(full&&lastTrimEnd!=end)){
            if(full)lastTrimEnd=end;
            return begin(anchor,true);
        }
        return null;
    }
}
