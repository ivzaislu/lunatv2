package app.lunatv.player.playback;

import androidx.media3.common.util.UnstableApi;
import app.lunatv.player.model.Channel;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** One process-owned writer. Control requests and lease cleanup never queue behind HTTP refresh. */
@UnstableApi
public final class TimeshiftService implements Closeable {
    public enum Phase { STOPPED, STARTING, RECORDING, FULL, RETRYING, ERROR }
    public static final class Status {
        public final long token,startMs,endMs;
        public final Phase phase;
        Status(long token,Phase phase,long start,long end){this.token=token;this.phase=phase;startMs=start;endMs=end;}
        public boolean available(){return endMs>startMs;}
    }
    private final File root;
    private final Executor callbacks;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService controls=Executors.newSingleThreadExecutor();
    private final AtomicLong generation=new AtomicLong();
    private volatile Status status=new Status(0,Phase.STOPPED,0,0);
    private volatile HlsTimeshiftCapture capture;
    private static final class Buffer {
        final long token;
        final TimeshiftRing ring;
        Buffer(long token,TimeshiftRing ring){this.token=token;this.ring=ring;}
    }
    private volatile Buffer buffer;
    private boolean cleaned;
    private int failures;
    private volatile boolean closed;
    public TimeshiftService(File root,Executor callbacks){this.root=root;this.callbacks=callbacks;}
    public Status status(){return status;}
    private void publish(long token,Phase phase){
        Buffer active=buffer;
        List<TimeshiftRing.Segment> segments=active==null||active.token!=token?Collections.emptyList():active.ring.snapshot();
        synchronized(this){if(token==generation.get())status=new Status(token,phase,segments.isEmpty()?0:segments.get(0).startMs,segments.isEmpty()?0:segments.get(segments.size()-1).endMs);}
    }
    private boolean current(long token){return !closed&&token==generation.get();}
    private synchronized long invalidate(Phase phase){
        long token=generation.incrementAndGet();HlsTimeshiftCapture old=capture;if(old!=null)old.close();
        status=new Status(token,phase,0,0);return token;
    }
    public synchronized long start(Channel stream,TimeshiftLimits limits){
        if(closed)throw new IllegalStateException("Time-shift service closed");
        long token=invalidate(Phase.STARTING);worker.execute(()->begin(token,stream,limits));return token;
    }
    private void begin(long token,Channel stream,TimeshiftLimits limits){
        if(!current(token))return;
        try{
            if(capture!=null){capture.close();capture=null;}
            Buffer old=buffer;
            if(old!=null){old.ring.close();if(old.ring.bytes()>0){worker.schedule(()->begin(token,stream,limits),250,TimeUnit.MILLISECONDS);return;}buffer=null;}
            if(!cleaned){TimeshiftStorage.clearAbandoned(root);cleaned=true;}
            TimeshiftRing ring=new TimeshiftRing(root,limits);buffer=new Buffer(token,ring);
            failures=0;
            HlsTimeshiftCapture next=new HlsTimeshiftCapture(ring,limits,stream.url,stream.headers);
            synchronized(this){if(!current(token)){next.close();return;}capture=next;}
            refresh(token);
        }catch(IOException|RuntimeException ex){publish(token,Phase.ERROR);}
    }
    private void refresh(long token){
        if(!current(token))return;
        long delay=1500;
        try{int added=capture.refresh();failures=0;publish(token,Phase.RECORDING);if(added==8)delay=100;}
        catch(TimeshiftRing.CapacityException full){failures=0;publish(token,Phase.FULL);delay=2500;}
        catch(HlsTimeshiftCapture.RequestFailure request){
            delay=request.retryable?RetryPolicy.delayMs(failures++):-1;
            if(delay<0){if(capture!=null)capture.close();publish(token,Phase.ERROR);return;}
            publish(token,Phase.RETRYING);
        }
        catch(IOException|RuntimeException failure){if(capture!=null)capture.close();publish(token,Phase.ERROR);return;}
        if(current(token))worker.schedule(()->refresh(token),delay,TimeUnit.MILLISECONDS);
    }
    /** Retain from an absolute buffer timestamp; callback owns a non-null result. */
    public void snapshot(long token,long fromMs,Consumer<TimeshiftPlayback> callback){
        controls.execute(()->{
            TimeshiftPlayback result=null;
            Buffer active=buffer;
            try{
                if(current(token)&&active!=null&&active.token==token)
                    result=new TimeshiftPlayback(active.ring,active.ring.generation(),Math.max(0,fromMs));
            }catch(IOException ignored){}
            final TimeshiftPlayback ready=result;
            callbacks.execute(()->{if(!current(token)){release(ready);callback.accept(null);}else callback.accept(ready);});
        });
    }
    public void release(TimeshiftPlayback playback){
        if(playback==null)return;
        Runnable cleanup=()->{
            try{playback.close();}
            catch(IOException ex){
                Buffer active=buffer;
                if(active!=null&&playback.owns(active.ring))publish(active.token,Phase.ERROR);
            }
        };
        try{controls.execute(cleanup);}catch(RejectedExecutionException shutdown){cleanup.run();}
    }
    public synchronized void stop(){
        long token=invalidate(Phase.STOPPED);worker.execute(()->{
            if(token!=generation.get())return;
            try{Buffer old=buffer;if(old!=null){old.ring.close();if(old.ring.bytes()==0)buffer=null;}}
            catch(IOException ex){publish(token,Phase.ERROR);}
        });
    }
    /** App lifetime/testing shutdown; normal screens use stop, keeping this shared worker reusable. */
    @Override public synchronized void close(){if(closed)return;closed=true;stop();controls.shutdown();worker.shutdown();}
}
