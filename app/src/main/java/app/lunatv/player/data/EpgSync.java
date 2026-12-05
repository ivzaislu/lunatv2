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
        String tag=source==null?"unknown":Integer.toHexString(source.id.hashCode());
        long start=System.nanoTime();
        android.util.Log.i("LunaEPG","feed="+tag+" stage=refresh start");
        try{
            int count=refreshInternal(source,null,now,pastDays,futureDays);
            android.util.Log.i("LunaEPG","feed="+tag+" result=ok programmes="+count+" ms="+((System.nanoTime()-start)/1000000));
            return count;
        }catch(SourceException failure){
            android.util.Log.w("LunaEPG","feed="+tag+" result="+failure.kind+" http="+failure.status+" ms="+((System.nanoTime()-start)/1000000));
            throw failure;
        }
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
                    android.util.Log.i("LunaEPG","feed="+Integer.toHexString(source.id.hashCode())+" stage=retry attempt="+(attempt+1)+" reason="+ex.kind+" http="+ex.status+" delayMs="+delay);
                    try{sleeper.sleep(delay);}catch(InterruptedException interrupted){
                        Thread.currentThread().interrupt();throw new SourceException(SourceException.Kind.CANCELLED);
                    }
                }
            }
            if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
            String tag=Integer.toHexString(source.id.hashCode());
            try(java.io.BufferedInputStream input=new java.io.BufferedInputStream(new FileInputStream(temp))){
                input.mark(2);int a=input.read(),b=input.read();input.reset();
                String format=a==0x1f&&b==0x8b?"gzip":a=='P'&&b=='K'?"zip":"xml-or-other";
                android.util.Log.i("LunaEPG","feed="+tag+" stage=parse format="+format+" bytes="+temp.length());
                // Include up to two days of padding for additive feed/channel time shifts.
                long from=Math.subtractExact(now,(pastDays+2)*DAY),until=Math.addExact(now,(futureDays+2)*DAY);
                return editOld==null?store.replaceIfActive(source,input,from,until,now):store.replaceEdited(editOld,source.endpoint,input,from,until,now);
            }catch(SourceException ex){throw ex;}
            catch(IOException ex){
                String reason="XML_OR_IO";
                String message=ex.getMessage();
                if("XMLTV DTDs are not allowed".equals(message))reason="DTD_REJECTED";
                else if("Not XMLTV".equals(message))reason="NOT_XMLTV";
                else if("Empty EPG import window".equals(message))reason="EMPTY_WINDOW";
                else if("EPG channel limit".equals(message)||"EPG programme limit".equals(message))reason="IMPORT_LIMIT";
                else if(ex instanceof java.util.zip.ZipException)reason="COMPRESSED_DATA";
                else if(ex instanceof java.io.EOFException)reason="TRUNCATED";
                else if(ex.getCause() instanceof org.xmlpull.v1.XmlPullParserException)reason="XML_SYNTAX";
                android.util.Log.w("LunaEPG","feed="+tag+" stage=parse reason="+reason+" errorClass="+ex.getClass().getSimpleName());
                throw new SourceException(Thread.currentThread().isInterrupted()?SourceException.Kind.CANCELLED:SourceException.Kind.INVALID_RESPONSE);
            }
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
        List<app.lunatv.player.model.EpgFeedInfo> feeds=store.feedInfo();
        android.util.Log.i("LunaEPG","pass start force="+force+" registered="+feeds.size());
        for(app.lunatv.player.model.EpgFeedInfo feed:feeds){
            if(Thread.currentThread().isInterrupted())break;
            if(!feed.active()||!force&&!EpgUpdatePolicy.due(true,feed.updatedAt,now,intervalHours))continue;
            try{
                EpgSource source=store.source(feed.id);
                if(!store.active(feed.id))continue;
                out.add(new Result(feed.id,refresh(source,now,pastDays,futureDays),null));
            }catch(SourceException ex){out.add(new Result(feed.id,0,ex.kind));}
            catch(RuntimeException ex){
                android.util.Log.w("LunaEPG","feed="+Integer.toHexString(feed.id.hashCode())+" result=LOCAL_STORAGE");
                out.add(new Result(feed.id,0,SourceException.Kind.LOCAL_STORAGE));
            }
            if(Thread.currentThread().isInterrupted())break;
        }
        int errors=0;for(Result result:out)if(result.failure!=null)errors++;
        android.util.Log.i("LunaEPG","pass end ok="+(out.size()-errors)+" errors="+errors+" interrupted="+Thread.currentThread().isInterrupted());
        return Collections.unmodifiableList(out);
    }
}
