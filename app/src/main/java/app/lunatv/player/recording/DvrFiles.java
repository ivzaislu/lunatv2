package app.lunatv.player.recording;

import app.lunatv.player.model.DvrJob;
import java.io.*;
import java.nio.channels.*;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.*;

/** Private persistent storage. Never recursively deletes data or overwrites an existing recording. */
public final class DvrFiles {
    public static final class StorageFailure extends IOException {StorageFailure(){super("Recording storage unavailable or full");}}
    public static final class Busy extends IOException {Busy(){super("Recording writer busy");}}
    private static final Pattern ID=Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final File root;
    private final LongSupplier quota,reserve;
    private static final Map<String,Map<String,Integer>> READERS=new HashMap<>();
    public DvrFiles(File root,LongSupplier quota,LongSupplier reserve){this.root=root;this.quota=quota;this.reserve=reserve;}
    private static void id(String id)throws StorageFailure{if(id==null||!ID.matcher(id).matches())throw new StorageFailure();}
    private static File safe(File base,File file)throws IOException{if(!base.equals(file.getCanonicalFile().getParentFile())||!file.getCanonicalFile().equals(file.getAbsoluteFile()))throw new StorageFailure();return file;}
    private static boolean ready(File base,DvrJob job)throws IOException{
        id(job.id);File file=safe(base,new File(base,job.id+".ts"));
        if(safe(base,new File(base,job.id+".part")).exists()||!file.isFile()||file.length()!=job.bytesWritten||file.length()<376||file.length()%188!=0)return false;
        byte[] first=new byte[376];try(DataInputStream input=new DataInputStream(new FileInputStream(file))){input.readFully(first);TransportPackets.validate(first,0,first.length);}catch(TransportPackets.Unsupported|EOFException invalid){return false;}return true;
    }
    public ReadLease openCompleted(DvrJob job)throws IOException{
        synchronized(READERS){File base=root.getCanonicalFile();if(job.state!=DvrJob.State.COMPLETED||!ready(base,job))throw new StorageFailure();return lease(base.getPath(),job.id,new File(base,job.id+".ts"),job.bytesWritten);}
    }
    private ReadLease lease(String base,String id,File file,long size){Map<String,Integer> counts=READERS.computeIfAbsent(base,k->new HashMap<>());counts.put(id,counts.getOrDefault(id,0)+1);return new ReadLease(base,id,file,size);}
    public final class ReadLease implements Closeable {
        private final String base,id;public final File file;public final long bytes;private boolean closed;
        private ReadLease(String base,String id,File file,long size){this.base=base;this.id=id;this.file=file;bytes=size;}
        public ReadLease retain()throws IOException{synchronized(READERS){if(closed)throw new StorageFailure();return lease(base,id,file,bytes);}}
        @Override public void close(){synchronized(READERS){if(closed)return;closed=true;Map<String,Integer> counts=READERS.get(base);int n=counts.get(id)-1;if(n==0)counts.remove(id);else counts.put(id,n);if(counts.isEmpty())READERS.remove(base);}}
    }
    public Session lock()throws IOException{
        File base=root.getCanonicalFile();if(!base.isDirectory()&&!base.mkdirs())throw new StorageFailure();
        File lock=new File(base,".writer.lock");if(!lock.getCanonicalFile().equals(lock.getAbsoluteFile())||(lock.exists()&&!lock.isFile()))throw new StorageFailure();
        RandomAccessFile handle=new RandomAccessFile(lock,"rw");FileLock lease=null;
        try{
            try{lease=handle.getChannel().tryLock();}catch(OverlappingFileLockException busy){throw new Busy();}
            if(lease==null)throw new Busy();return new Session(base,handle,lease);
        }catch(IOException|RuntimeException ex){if(lease!=null)lease.release();handle.close();throw ex;}
    }
    public final class Session implements Closeable {
        private final File base;private final RandomAccessFile lockHandle;private final FileLock lease;
        private long used;private boolean closed;private Writer writer;
        private Session(File base,RandomAccessFile handle,FileLock lease)throws IOException{
            this.base=base;lockHandle=handle;this.lease=lease;
            File[] files=base.listFiles();if(files==null||files.length>4096)throw new StorageFailure();
            for(File file:files){safe(file);if(!file.isFile())throw new StorageFailure();long size=file.length();if(size>Long.MAX_VALUE-used)throw new StorageFailure();used+=size;}
        }
        private void current()throws StorageFailure{if(closed)throw new StorageFailure();}
        private File safe(File file)throws IOException{
            return DvrFiles.safe(base,file);
        }
        private File file(String id,String suffix)throws IOException{id(id);return safe(new File(base,id+suffix));}
        public long bytes(String id)throws IOException{current();File part=file(id,".part"),ready=file(id,".ts");long a=part.length(),b=ready.length();if(b>Long.MAX_VALUE-a)throw new StorageFailure();return a+b;}
        public boolean ready(DvrJob job)throws IOException{
            current();return DvrFiles.ready(base,job);
        }
        public void delete(String id)throws IOException{
            current();if(writer!=null)throw new Busy();
            synchronized(READERS){Map<String,Integer> counts=READERS.get(base.getPath());if(counts!=null&&counts.getOrDefault(id,0)>0)throw new Busy();
                for(String suffix:new String[]{".part",".ts"}){File file=file(id,suffix);if(file.exists()){if(!file.isFile())throw new StorageFailure();long size=file.length();if(!file.delete())throw new StorageFailure();used-=size;}}
            }
        }
        public File completed(DvrJob job)throws IOException{if(job.state!=DvrJob.State.COMPLETED||!ready(job))throw new StorageFailure();return file(job.id,".ts");}
        public Writer begin(String id)throws IOException{
            current();if(writer!=null)throw new Busy();File part=file(id,".part"),ready=file(id,".ts");
            if(ready.exists()||part.exists()||!part.createNewFile())throw new StorageFailure();
            writer=new Writer(part,ready,new FileOutputStream(part));return writer;
        }
        public final class Writer implements Closeable {
            private final File part,ready;private final FileOutputStream output;private long bytes;private boolean finished,published,synced,failed;
            private Writer(File part,File ready,FileOutputStream output){this.part=part;this.ready=ready;this.output=output;}
            public long bytes(){return bytes;}
            public void append(byte[] buffer,int off,int count)throws IOException{
                current();if(finished||failed)throw new StorageFailure();
                try{
                    TransportPackets.validate(buffer,off,count);
                    long limit=quota.getAsLong(),free=base.getUsableSpace(),reserved=reserve.getAsLong();
                    if(limit<0||reserved<0||used>limit||count>limit-used||free<reserved||count>free-reserved)throw new StorageFailure();
                    // Charge before IO. A short/failed write remains a partial artifact, never a published recording.
                    used+=count;output.write(buffer,off,count);bytes+=count;
                }catch(IOException|RuntimeException failure){failed=true;throw failure;}
            }
            public void publish()throws IOException{
                current();if(failed||bytes<376||bytes%188!=0||(finished&&!synced))throw new StorageFailure();
                try{
                    if(!finished){output.flush();output.getFD().sync();close();synced=true;}
                    if(!safe(part).isFile()||part.length()!=bytes||safe(ready).exists()||!part.renameTo(ready))throw new StorageFailure();
                    published=true;
                }catch(IOException|RuntimeException failure){failed=true;throw failure;}
            }
            public void unpublish()throws IOException{if(published){if(part.exists()||!ready.renameTo(part))throw new StorageFailure();published=false;}}
            @Override public void close()throws IOException{if(!finished){finished=true;try{output.close();}catch(IOException|RuntimeException failure){failed=true;throw failure;}}}
        }
        @Override public void close()throws IOException{
            if(closed)return;closed=true;try{if(writer!=null)writer.close();}finally{try{lease.release();}finally{lockHandle.close();}}
        }
    }
}
