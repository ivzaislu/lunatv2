package app.lunatv.player.recording;

import android.os.SystemClock;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;

/** Explicit worker executor, not an Android background scheduler. Direct clear MPEG-TS and bounded clear/muxed TS HLS. */
public final class DvrRecorder implements Closeable {
    public interface Clock {long wallMs();long elapsedMs();}
    private enum Stop { NONE, END, INVALID, USER, SYSTEM }
    private final DvrService jobs;private final SourceService sources;private final DvrFiles files;private final Clock clock;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService monitor=Executors.newSingleThreadScheduledExecutor();
    private static OkHttpClient newClient(){return new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).connectTimeout(10,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).build();}
    private volatile OkHttpClient client=newClient();
    private volatile String networkFailure;
    private volatile Run running;private boolean recovered,closed;private Future<DvrJob> task;
    private final java.util.List<Future<DvrJob>> queued=new java.util.ArrayList<>();
    private final java.util.Set<String> systemBlocked=ConcurrentHashMap.newKeySet();
    public DvrRecorder(DvrService jobs,SourceService sources,DvrFiles files){this(jobs,sources,files,new Clock(){public long wallMs(){return System.currentTimeMillis();}public long elapsedMs(){return SystemClock.elapsedRealtime();}});}
    public DvrRecorder(DvrService jobs,SourceService sources,DvrFiles files,Clock clock){this.jobs=jobs;this.sources=sources;this.files=files;this.clock=clock;}
    public synchronized Future<DvrJob> runNext(){
        if(closed)throw new IllegalStateException("Recording executor closed");
        if(task==null||task.isDone())task=worker.submit(()->recordNext(null));return task;
    }
    /** A deliberate new job waits for cancellation/cleanup of the previous writer instead of sharing its Future. */
    public synchronized Future<DvrJob> enqueueNext(){
        return enqueue(null);
    }
    public synchronized Future<DvrJob> enqueue(String jobId){
        if(closed)throw new IllegalStateException("Recording executor closed");queued.removeIf(Future::isDone);
        if(queued.size()>=16)throw new RejectedExecutionException("Recording queue full");Future<DvrJob> next=worker.submit(()->recordNext(jobId));queued.add(next);return next;
    }
    public void stopCurrent(){Run run=running;if(run!=null)run.stop(Stop.USER);}
    public void stop(String jobId){Run run=running;if(run!=null&&run.claim.job.id.equals(jobId))run.stop(Stop.USER);}
    public void stopForSystem(String jobId){if(jobId==null)return;systemBlocked.add(jobId);Run run=running;if(run!=null&&run.claim.job.id.equals(jobId))run.stop(Stop.SYSTEM);}
    private final class Run {
        final DvrService.Claim claim;final long wall,elapsed;final Thread thread=Thread.currentThread();
        final AtomicReference<Stop> stopped=new AtomicReference<>(Stop.NONE);volatile Call call;private volatile boolean retired;long lastData=-1;boolean hlsPending;
        Run(DvrService.Claim claim){this.claim=claim;wall=claim.job.startedMs;elapsed=clock.elapsedMs();}
        long now(){long delta=clock.elapsedMs()-elapsed;if(delta<0||delta>Long.MAX_VALUE-wall)throw new IllegalStateException("Recording clock unavailable");return wall+delta;}
        synchronized void stop(Stop reason){if(!retired&&stopped.compareAndSet(Stop.NONE,reason)){Call request=call;if(request!=null)request.cancel();thread.interrupt();}}
        // Cancellation must finish delivering its interrupt before this shared worker serves another job.
        synchronized void retire(){retired=true;Thread.interrupted();}
        void sample(){
            if(retired)return;
            try{
                if(thread.isInterrupted()){stop(Stop.USER);return;}
                if(now()>=claim.job.captureEndMs){stop(Stop.END);return;}
                if(!jobs.active(claim,now()))stop(Stop.INVALID);
            }catch(RuntimeException invalid){stop(Stop.INVALID);}
        }
    }
    private void recover(DvrFiles.Session session){
        if(!recovered)jobs.recoverInterrupted(clock.wallMs());
        try{for(int offset=0;offset<1000;offset+=100){java.util.List<DvrJob> page=jobs.list(100,offset);for(DvrJob job:page)if(job.terminal())jobs.reconcileFile(job.id,session.bytes(job.id),session.ready(job),clock.wallMs());if(page.size()<100)break;}}
        catch(IOException failure){throw new SecretStorageException();}
        recovered=true;
    }
    private DvrJob recordNext()throws IOException{
        return recordNext(null);
    }
    private DvrJob recordNext(String requestedId)throws IOException{
        DvrService.Claim claim=null;
        try(DvrFiles.Session session=files.lock()){
            recover(session);
            // Cancellation can penalize a route in OkHttp. A new user job must not inherit that route history.
            client.connectionPool().evictAll();client=newClient();
            if(requestedId!=null&&systemBlocked.contains(requestedId)){jobs.restrict(requestedId,clock.wallMs());return jobs.get(requestedId);}
            claim=jobs.claimNext(clock.wallMs(),requestedId);if(claim==null)return null;
            execute(claim,session);return jobs.get(claim.job.id);
        }catch(DvrFiles.Busy busy){return null;}
        catch(IOException|RuntimeException storage){if(claim!=null){jobs.fail(claim,DvrJob.Reason.STORAGE,clock.wallMs());return jobs.get(claim.job.id);}throw new IOException("Recording storage unavailable");}
    }
    private void execute(DvrService.Claim claim,DvrFiles.Session session)throws IOException{
        Run run=new Run(claim);running=run;ScheduledFuture<?> watch=null;
        DvrFiles.Session.Writer output=null;
        try{
            if(systemBlocked.contains(claim.job.id)){run.stop(Stop.SYSTEM);finishStopped(run,null,session);return;}
            watch=monitor.scheduleWithFixedDelay(run::sample,0,100,TimeUnit.MILLISECONDS);
            Channel stream=jobs.resolve(claim,sources,run::now);
            if(run.stopped.get()!=Stop.NONE){finishStopped(run,null,session);return;}
            HttpUrl url=HttpUrl.parse(stream.url);if(url==null||!url.username().isEmpty()||!url.password().isEmpty())throw new TransportPackets.Unsupported();
            try(Response response=request(run,url,url,stream)){
                try{output=session.begin(claim.job.id);}catch(IOException storage){throw new DvrFiles.StorageFailure();}
                BufferedInputStream input=new BufferedInputStream(response.body().byteStream());input.mark(3);int first=input.read();input.reset();
                if(first=='#'||first==0xEF)captureHls(run,url,stream,input,output);
                else copy(run,input,output);
                run.sample();
                if(run.stopped.get()==Stop.NONE){jobs.fail(claim,DvrJob.Reason.INCOMPLETE,run.now());run.stop(Stop.INVALID);}
                finishStopped(run,output,session);
            }
        }catch(TransportPackets.Unsupported unsupported){jobs.fail(claim,DvrJob.Reason.UNSUPPORTED,run.now());run.stop(Stop.INVALID);}
        catch(DvrHlsCapture.Incomplete gap){jobs.fail(claim,DvrJob.Reason.INCOMPLETE,run.now());run.stop(Stop.INVALID);}
        catch(DvrFiles.StorageFailure storage){jobs.fail(claim,DvrJob.Reason.STORAGE,run.now());run.stop(Stop.INVALID);}
        catch(SourceException source){if(run.stopped.get()==Stop.NONE){jobs.fail(claim,source.kind==SourceException.Kind.UNSUPPORTED_FORMAT?DvrJob.Reason.UNSUPPORTED:DvrJob.Reason.NETWORK,run.now());run.stop(Stop.INVALID);}finishStopped(run,output,session);}
        catch(IOException network){networkFailure=network.getClass().getSimpleName()+java.util.Arrays.toString(java.util.Arrays.copyOf(network.getStackTrace(),Math.min(5,network.getStackTrace().length)));run.sample();if(run.stopped.get()==Stop.NONE){jobs.fail(claim,DvrJob.Reason.NETWORK,run.now());run.stop(Stop.INVALID);}finishStopped(run,output,session);}
        catch(RuntimeException failure){if(run.stopped.get()==Stop.USER)jobs.cancel(claim.job.id,run.now());else if(run.stopped.get()==Stop.SYSTEM)jobs.interrupt(claim,run.now());else jobs.fail(claim,DvrJob.Reason.STORAGE,run.now());run.stop(Stop.INVALID);}
        finally{
            if(watch!=null)watch.cancel(false);run.retire();Call call=run.call;if(call!=null)call.cancel();Thread.interrupted();
            try{
                if(output!=null)output.close();DvrJob finalJob=jobs.get(claim.job.id);
                if(finalJob!=null&&finalJob.terminal())jobs.reconcileFile(finalJob.id,session.bytes(finalJob.id),session.ready(finalJob),run.now());
            }finally{running=null;Thread.interrupted();}
        }
    }
    private Response request(Run run,HttpUrl origin,HttpUrl url,Channel stream)throws IOException{
        run.sample();if(run.stopped.get()!=Stop.NONE)throw new InterruptedIOException();
        Request.Builder request=new Request.Builder().url(url).header("User-Agent","LunaTV");
        if(origin.scheme().equals(url.scheme())&&origin.host().equals(url.host())&&origin.port()==url.port())
            for(java.util.Map.Entry<String,String> header:stream.headers.entrySet())if(!header.getKey().equalsIgnoreCase("Range")&&!header.getKey().equalsIgnoreCase("Host")&&!header.getKey().equalsIgnoreCase("Content-Length"))request.header(header.getKey(),header.getValue());
        request.header("Accept-Encoding","identity");run.call=client.newCall(request.build());
        if(run.stopped.get()!=Stop.NONE){run.call.cancel();throw new InterruptedIOException();}
        Response response=run.call.execute();if(response.code()!=200||response.body()==null){response.close();throw new IOException("Recording request rejected");}return response;
    }
    private void captureHls(Run run,HttpUrl url,Channel stream,InputStream input,DvrFiles.Session.Writer output)throws IOException{
        DvrHlsCapture capture=new DvrHlsCapture(url,new DvrHlsCapture.Sink(){
            public Response get(HttpUrl resource)throws IOException{return request(run,url,resource,stream);}
            public void check()throws IOException{run.sample();if(run.stopped.get()!=Stop.NONE)throw new InterruptedIOException();}
            public void segmentStarted(){run.hlsPending=true;}
            public void append(byte[] bytes)throws IOException{
                check();if(!jobs.active(run.claim,run.now())){run.stop(Stop.INVALID);throw new InterruptedIOException();}
                try{output.append(bytes,0,bytes.length);}catch(TransportPackets.Unsupported invalid){throw invalid;}catch(IOException storage){throw new DvrFiles.StorageFailure();}
                run.hlsPending=false;run.lastData=clock.elapsedMs();if(!jobs.progress(run.claim,output.bytes(),run.now())){run.stop(Stop.INVALID);throw new InterruptedIOException();}
            }
        });
        DvrHlsCapture.Result result=capture.begin(input);
        while(run.stopped.get()==Stop.NONE){
            if(result.ended)throw new DvrHlsCapture.Incomplete();
            try{Thread.sleep(result.reloadMs);}catch(InterruptedException stopped){run.sample();throw new InterruptedIOException();}
            run.sample();if(run.stopped.get()==Stop.NONE)result=capture.refresh();
        }
    }
    private void copy(Run run,InputStream input,DvrFiles.Session.Writer output)throws IOException{
        byte[] buffer=new byte[188*174];int pending=0;long reported=0,last=run.now();
        while(run.stopped.get()==Stop.NONE){
            run.sample();if(run.stopped.get()!=Stop.NONE)break;
            int n=input.read(buffer,pending,buffer.length-pending);if(n<0)return;if(n==0)continue;
            if(run.stopped.get()!=Stop.NONE)break;
            int total=pending+n,full=total-total%188;
            if(total>0&&(buffer[0]&255)!=0x47)throw new TransportPackets.Unsupported();
            if(full>0){
                if(!jobs.active(run.claim,run.now())){run.sample();break;}
                run.lastData=clock.elapsedMs();
                try{output.append(buffer,0,full);}catch(TransportPackets.Unsupported invalid){throw invalid;}catch(IOException storage){throw new DvrFiles.StorageFailure();}
                long now=run.now();if(output.bytes()-reported>=1024*1024||now-last>=1000){if(!jobs.progress(run.claim,output.bytes(),now)){run.stop(Stop.INVALID);break;}reported=output.bytes();last=now;}
            }
            pending=total-full;if(pending>0)System.arraycopy(buffer,full,buffer,0,pending);
        }
    }
    private void finishStopped(Run run,DvrFiles.Session.Writer output,DvrFiles.Session session)throws IOException{
        Thread.interrupted();Stop stop=run.stopped.get();
        if(stop==Stop.USER)jobs.cancel(run.claim.job.id,run.now());
        else if(stop==Stop.SYSTEM)jobs.interrupt(run.claim,run.now());
        else if(stop==Stop.INVALID)jobs.fail(run.claim,DvrJob.Reason.INCOMPLETE,run.now());
        if(output!=null){
            try{
                if(stop==Stop.END&&!run.hlsPending&&output.bytes()>=376&&run.lastData>=0&&clock.elapsedMs()-run.lastData<=5000&&jobs.owns(run.claim,run.now())&&jobs.progress(run.claim,output.bytes(),run.now())){
                    // Reopen-free sync/publication must happen before COMPLETED. A rejected DB commit rolls back visibility.
                    boolean committed=false;
                    try{output.publish();DvrJob current=jobs.get(run.claim.job.id);
                        if(session.ready(current))committed=jobs.complete(run.claim,run.now());else jobs.fail(run.claim,DvrJob.Reason.STORAGE,run.now());
                    }finally{if(!committed)output.unpublish();}
                }else{output.close();if(stop==Stop.END)jobs.fail(run.claim,DvrJob.Reason.INCOMPLETE,run.now());}
            }catch(IOException storage){jobs.fail(run.claim,DvrJob.Reason.STORAGE,run.now());throw new DvrFiles.StorageFailure();}
        }else if(stop==Stop.END)jobs.fail(run.claim,DvrJob.Reason.INCOMPLETE,run.now());
    }
    /** Blocking shutdown join for service teardown off the UI thread, and tests. */
    public boolean awaitStopped(long millis)throws InterruptedException{
        long began=System.nanoTime();if(!worker.awaitTermination(millis,TimeUnit.MILLISECONDS))return false;
        long remaining=Math.max(0,TimeUnit.MILLISECONDS.toNanos(millis)-(System.nanoTime()-began));return monitor.awaitTermination(remaining,TimeUnit.NANOSECONDS);
    }
    @Override public synchronized void close(){if(closed)return;closed=true;stopCurrent();if(task!=null)task.cancel(true);for(Future<DvrJob> queuedTask:queued)queuedTask.cancel(true);worker.shutdownNow();monitor.shutdownNow();client.connectionPool().evictAll();}
}
