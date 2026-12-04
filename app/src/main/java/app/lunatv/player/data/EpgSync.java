package app.lunatv.player.data;

import app.lunatv.player.model.EpgSource;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Blocking synchronization service. Invoke on one dedicated worker, not the UI thread.
 * Scheduling and per-feed persistent update settings belong to application integration.
 */
public final class EpgSync {
    private static final long DAY=86400000L;
    public interface Sleeper {void sleep(long delay)throws InterruptedException;}
    public static final class Result {
        public final String feedId;
        public final int programmes;
        public final SourceException.Kind failure;
        Result(String id,int programmes,SourceException.Kind failure){feedId=id;this.programmes=programmes;this.failure=failure;}
    }
    private final EpgStore store;
    private final EpgClient client;
    private final File cache;
    private final Sleeper sleeper;
    public EpgSync(EpgStore store,File cache){this(store,new EpgClient(),cache,Thread::sleep);}
    EpgSync(EpgStore store,EpgClient client,File cache,Sleeper sleeper){this.store=store;this.client=client;this.cache=cache;this.sleeper=sleeper;}
    public synchronized int refresh(EpgSource source,long now,int pastDays,int futureDays)throws SourceException{
        return refreshInternal(source,null,now,pastDays,futureDays);
    }
    synchronized int editEndpoint(EpgSource old,String endpoint,long now,int pastDays,int futureDays)throws SourceException{
        if(old==null||old.ownerSource!=null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        EpgSource candidate=new EpgSource(old.id,old.name,endpoint,true,old.priority,old.shiftMinutes,old.updatedAt);
        return refreshInternal(candidate,old,now,pastDays,futureDays);
    }
    private int refreshInternal(EpgSource source,EpgSource editOld,long now,int pastDays,int futureDays)throws SourceException{
        if(source==null||!source.enabled||now<=0||pastDays<0||pastDays>30||futureDays<1||futureDays>30)
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        File temp;
        try{temp=File.createTempFile("epg-",".download",cache);}
        catch(IOException|RuntimeException ex){throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
        try{
            for(int attempt=0;;attempt++){
                try{client.download(source,temp);break;}
                catch(SourceException ex){
                    long delay=EpgUpdatePolicy.retryDelay(attempt);
                    if(delay<0||!EpgUpdatePolicy.retryable(ex))throw ex;
                    try{sleeper.sleep(delay);}catch(InterruptedException interrupted){
                        Thread.currentThread().interrupt();throw new SourceException(SourceException.Kind.CANCELLED);
                    }
                }
            }
            if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
            try(FileInputStream input=new FileInputStream(temp)){
                // Include up to two days of padding for additive feed/channel time shifts.
                long from=Math.subtractExact(now,(pastDays+2)*DAY),until=Math.addExact(now,(futureDays+2)*DAY);
                return editOld==null?store.replaceIfActive(source,input,from,until,now):store.replaceEdited(editOld,source.endpoint,input,from,until,now);
            }catch(SourceException ex){throw ex;}
            catch(IOException ex){throw new SourceException(Thread.currentThread().isInterrupted()?SourceException.Kind.CANCELLED:SourceException.Kind.INVALID_RESPONSE);}
            catch(RuntimeException ex){throw new SourceException(SourceException.Kind.LOCAL_STORAGE);}
        }finally{temp.delete();}
    }
    /** Remove abandoned files only when no synchronization is running on this cache. */
    public synchronized void cleanCache(){
        File[] files=cache.listFiles();if(files==null)return;
        for(File file:files)if(file.isFile()&&file.getName().startsWith("epg-")&&file.getName().endsWith(".download"))file.delete();
    }
    /** One explicit pass; no background scheduling is started here. */
    public synchronized List<Result> refreshDue(long now,int intervalHours,int pastDays,int futureDays){return refreshPass(now,intervalHours,pastDays,futureDays,false);}
    public synchronized List<Result> refreshAll(long now,int pastDays,int futureDays){return refreshPass(now,0,pastDays,futureDays,true);}
    private List<Result> refreshPass(long now,int intervalHours,int pastDays,int futureDays,boolean force){
        List<Result> out=new ArrayList<>();
        for(EpgSource source:store.activeSources()){
            if(Thread.currentThread().isInterrupted())break;
            if(!force&&!EpgUpdatePolicy.due(source,now,intervalHours))continue;
            try{out.add(new Result(source.id,refresh(source,now,pastDays,futureDays),null));}
            catch(SourceException ex){out.add(new Result(source.id,0,ex.kind));if(Thread.currentThread().isInterrupted())break;}
        }
        return Collections.unmodifiableList(out);
    }
}
