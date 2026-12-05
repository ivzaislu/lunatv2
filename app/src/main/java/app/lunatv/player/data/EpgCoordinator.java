package app.lunatv.player.data;

import app.lunatv.player.model.EpgProgramme;
import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.EpgFeedInfo;
import app.lunatv.player.model.EpgChannel;
import app.lunatv.player.model.EpgMatch;
import java.io.File;
import java.util.Collections;
import java.util.List;

/** Application-side EPG facade. One update pass across Activity instances at a time.
 * Call network/import methods off the UI thread; read methods use a separate caller worker.
 */
public final class EpgCoordinator {
    private static final Object UPDATE_LOCK=new Object();
    private final EpgStore store;
    private final File cache;
    public EpgCoordinator(EpgStore store,File cache){this.store=store;this.cache=cache;}
    public void add(EpgSource source){synchronized(UPDATE_LOCK){store.register(source);}}
    public List<EpgFeedInfo> feeds(){return store.feedInfo();}
    public EpgSource source(String id){return store.source(id);}
    public void configure(String id,String name,boolean enabled,int priority,int shift){
        synchronized(UPDATE_LOCK){store.configure(id,name,enabled,priority,shift);}
    }
    public void deleteIndependent(String id){
        synchronized(UPDATE_LOCK){
            if(store.source(id).ownerSource!=null)throw new IllegalArgumentException("Discovered feed");
            store.delete(id);
        }
    }
    private EpgSync preparedSync(){
        if(!cache.isDirectory()&&!cache.mkdirs())throw new IllegalStateException("EPG cache unavailable");
        EpgSync sync=new EpgSync(store,cache);sync.cleanCache();return sync;
    }
    public int refreshOne(String id,long now,int past,int future)throws SourceException{
        synchronized(UPDATE_LOCK){
            try{store.reconcileDiscovered();}
            catch(RuntimeException failure){android.util.Log.w("LunaEPG","stage=discovery result=LOCAL_STORAGE");}
            if(!store.active(id))throw new SourceException(SourceException.Kind.INVALID_SOURCE);
            return preparedSync().refresh(store.source(id),now,past,future);
        }
    }
    public int editEndpoint(EpgSource old,String endpoint,long now,int past,int future)throws SourceException{
        synchronized(UPDATE_LOCK){return preparedSync().editEndpoint(old,endpoint,now,past,future);}
    }
    public List<EpgChannel> searchChannels(String feed,String query,int limit,int offset){return store.searchChannels(feed,query,limit,offset);}
    public EpgMatch manualBinding(String source,String key){return store.manualBinding(source,key);}
    public void bind(String source,String key,String feed,String channel,int shift){
        synchronized(UPDATE_LOCK){if(!store.active(feed))throw new IllegalArgumentException("Inactive guide");store.bind(source,key,feed,channel,shift);}
    }
    public void unbind(String source,String key){synchronized(UPDATE_LOCK){store.unbind(source,key);}}
    /** Read one visible viewport, never an entire provider guide into memory. */
    public List<List<EpgProgramme>> viewport(List<app.lunatv.player.model.StoredChannel> rows,long from,long until){
        if(rows.size()>16||from>=until||until-from>7200000L)throw new IllegalArgumentException("Invalid EPG viewport");
        List<List<EpgProgramme>> result=new java.util.ArrayList<>();
        for(app.lunatv.player.model.StoredChannel row:rows){
            if(Thread.currentThread().isInterrupted())throw new IllegalStateException("Guide read interrupted");
            result.add(store.programmes(store.match(row.sourceId,row.key),from,until,256));
        }
        return Collections.unmodifiableList(result);
    }
    /** One channel and one local calendar day (including DST changes). */
    public List<EpgProgramme> channelDay(app.lunatv.player.model.StoredChannel row,long from,long until){
        if(row==null||from>=until||until-from>27*3600000L)throw new IllegalArgumentException("Invalid guide day");
        return store.programmes(store.match(row.sourceId,row.key),from,until,2000);
    }
    public EpgProgramme current(String sourceId,String channelKey,long now){
        return store.current(store.match(sourceId,channelKey),now);
    }
    public List<EpgSync.Result> update(boolean force,long now,int hours,int pastDays,int futureDays){
        synchronized(UPDATE_LOCK){
            if(Thread.currentThread().isInterrupted())return Collections.emptyList();
            boolean discoveryFailed=false;
            try{store.reconcileDiscovered();}
            catch(RuntimeException failure){discoveryFailed=true;android.util.Log.w("LunaEPG","stage=discovery result=LOCAL_STORAGE");}
            EpgSync sync=preparedSync();
            if(!force&&hours==0)return Collections.emptyList();
            List<EpgSync.Result> results=force?sync.refreshAll(now,pastDays,futureDays):sync.refreshDue(now,hours,pastDays,futureDays);
            if(!discoveryFailed)return results;
            List<EpgSync.Result> combined=new java.util.ArrayList<>(results);
            combined.add(new EpgSync.Result("",0,SourceException.Kind.LOCAL_STORAGE));
            return Collections.unmodifiableList(combined);
        }
    }
}
