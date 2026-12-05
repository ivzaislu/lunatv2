package app.lunatv.player.ui;

/** Retain only an unfinished page read, never a dialog or a channel selection. */
final class MultiviewChooserState {
    static final class Request {
        final int slot,offset;
        private Request(int slot,int offset){this.slot=slot;this.offset=offset;}
    }
    private Request pending,stopped,restored;
    private static Request valid(int slot,int offset){
        return slot>=0&&slot<2&&offset>=0&&offset%100==0?new Request(slot,offset):null;
    }
    Request begin(int slot,int offset){
        Request next=valid(slot,offset);
        if(next!=null){pending=next;stopped=null;restored=null;}
        return next;
    }
    boolean complete(Request request){
        if(request==null||pending!=request)return false;
        pending=null;return true;
    }
    void stop(){stopped=pending;pending=null;}
    void restore(int slot,int offset){restored=valid(slot,offset);}
    Request start(){Request next=restored;restored=null;stopped=null;return next;}
    Request saved(){return pending!=null?pending:restored!=null?restored:stopped;}
    void discard(){pending=null;stopped=null;restored=null;}
}
