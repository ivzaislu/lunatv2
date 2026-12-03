package app.lunatv.player.data;

import app.lunatv.player.model.EpgProgramme;
import app.lunatv.player.model.EpgSource;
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
    public EpgProgramme current(String sourceId,String channelKey,long now){
        return store.current(store.match(sourceId,channelKey),now);
    }
    public List<EpgSync.Result> update(boolean force,long now,int hours,int pastDays,int futureDays){
        synchronized(UPDATE_LOCK){
            if(Thread.currentThread().isInterrupted())return Collections.emptyList();
            store.reconcileDiscovered();
            if(!force&&hours==0)return Collections.emptyList();
            if(!cache.isDirectory()&&!cache.mkdirs())throw new IllegalStateException("EPG cache unavailable");
            EpgSync sync=new EpgSync(store,cache);
            sync.cleanCache();
            return force?sync.refreshAll(now,pastDays,futureDays):sync.refreshDue(now,hours,pastDays,futureDays);
        }
    }
}
