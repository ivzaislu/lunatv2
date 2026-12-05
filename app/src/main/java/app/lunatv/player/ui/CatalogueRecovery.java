package app.lunatv.player.ui;

/** Main-thread guard for initial/recovery reads; a loaded empty catalogue is still a success. */
public final class CatalogueRecovery {
    private long version;
    private boolean pending,failed;
    public long begin(boolean ready){
        if(ready||pending)return 0;
        pending=true;failed=false;return ++version;
    }
    public boolean complete(long ticket,boolean success){
        if(!pending||ticket!=version)return false;
        pending=false;failed=!success;return true;
    }
    public void invalidate(){version++;pending=false;failed=false;}
    public boolean failed(){return failed;}
}
