package app.lunatv.player.data;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import app.lunatv.player.model.HistoryEntry;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Process-owned serial history worker. Accepted writes survive Activity recreation.
 * All completion callbacks run on the main thread; null indicates a storage failure.
 */
public final class HistoryService {
    private final HistoryStore store;
    private final SharedPreferences prefs;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    HistoryService(HistoryStore store,SharedPreferences prefs){this.store=store;this.prefs=prefs;}
    public boolean enabled(){return prefs.getBoolean("enabled",true);}
    public void setEnabled(boolean enabled){prefs.edit().putBoolean("enabled",enabled).apply();}
    public void load(Consumer<List<HistoryEntry>> completion){submit(()->{},completion);}
    public void clear(Consumer<List<HistoryEntry>> completion){submit(store::clear,completion);}
    public void record(String source,String key,long time,Consumer<List<HistoryEntry>> completion){
        if(enabled())submit(()->store.record(source,key,time),completion);
    }
    private void submit(Runnable action,Consumer<List<HistoryEntry>> completion){
        worker.execute(()->{
            List<HistoryEntry> entries=null;
            try{action.run();entries=store.entries();}catch(RuntimeException ignored){}
            final List<HistoryEntry> result=entries;main.post(()->completion.accept(result));
        });
    }
}
