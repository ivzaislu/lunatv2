package app.lunatv.player.playback;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;

/** Order pending progress writes for one identity across recreated player Activities. */
public final class FiniteProgressWrites {
    private static final Map<List<String>,Lane> lanes=new HashMap<>();
    private static final class Lane {
        long issued,attempted;
        int outstanding;
    }
    private FiniteProgressWrites(){}
    public static void enqueue(Executor worker,Runnable write,String... identity){
        List<String> key=new ArrayList<>(Arrays.asList(identity));
        Lane lane;long version;
        synchronized(lanes){
            lane=lanes.computeIfAbsent(key,unused->new Lane());
            version=++lane.issued;lane.outstanding++;
        }
        // A caller-owned executor drains submitted progress on destroy, not shutdownNow.
        try{
            worker.execute(new FutureTask<Void>(()->{
                try{
                    synchronized(lane){
                        if(version>lane.attempted){lane.attempted=version;write.run();}
                    }
                }finally{release(key,lane);}
            },null));
        }catch(java.util.concurrent.RejectedExecutionException rejected){release(key,lane);throw rejected;}
    }
    private static void release(List<String> key,Lane lane){
        synchronized(lanes){if(--lane.outstanding==0)lanes.remove(key,lane);}
    }
}
