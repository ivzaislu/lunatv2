package app.lunatv.player.recording;

import app.lunatv.player.model.DvrJob;
import java.io.*;
import java.nio.channels.*;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/** Private persistent storage. Never recursively deletes data or overwrites an existing recording. */
public final class DvrFiles {
    public static final class StorageFailure extends IOException {StorageFailure(){super("Recording storage unavailable or full");}}
    public static final class Busy extends IOException {Busy(){super("Recording writer busy");}}
    private static final Pattern ID=Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final File root;
    private final LongSupplier quota,reserve;
    public DvrFiles(File root,LongSupplier quota,LongSupplier reserve){this.root=root;this.quota=quota;this.reserve=reserve;}
    private static void id(String id)throws StorageFailure{if(id==null||!ID.matcher(id).matches())throw new StorageFailure();}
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
            if(!base.equals(file.getCanonicalFile().getParentFile())||!file.getCanonicalFile().equals(file.getAbsoluteFile()))throw new StorageFailure();return file;
        }
        private File file(String id,String suffix)throws IOException{id(id);return safe(new File(base,id+suffix));}
        public long bytes(String id)throws IOException{current();File part=file(id,".part"),ready=file(id,".ts");long a=part.length(),b=ready.length();if(b>Long.MAX_VALUE-a)throw new StorageFailure();return a+b;}
        public boolean ready(DvrJob job)throws IOException{
            current();File ready=file(job.id,".ts");if(file(job.id,".part").exists()||!ready.isFile()||ready.length()!=job.bytesWritten||ready.length()<376||ready.length()%188!=0)return false;
            byte[] first=new byte[376];try(DataInputStream input=new DataInputStream(new FileInputStream(ready))){input.readFully(first);TransportPackets.validate(first,0,first.length);}catch(TransportPackets.Unsupported|EOFException invalid){return false;}return true;
        }
        public File completed(DvrJob job)throws IOException{if(job.state!=DvrJob.State.COMPLETED||!ready(job))throw new StorageFailure();return file(job.id,".ts");}
        public Writer begin(String id)throws IOException{
            current();if(writer!=null)throw new Busy();File part=file(id,".part"),ready=file(id,".ts");
            if(ready.exists()||part.exists()||!part.createNewFile())throw new StorageFailure();
            writer=new Writer(part,ready,new FileOutputStream(part));return writer;
        }
        public final class Writer implements Closeable {
            private final File part,ready;private final FileOutputStream output;private long bytes;private boolean finished,published,synced;
            private Writer(File part,File ready,FileOutputStream output){this.part=part;this.ready=ready;this.output=output;}
            public long bytes(){return bytes;}
            public void append(byte[] buffer,int off,int count)throws IOException{
                current();if(finished)throw new StorageFailure();TransportPackets.validate(buffer,off,count);
                long limit=quota.getAsLong(),free=base.getUsableSpace(),reserved=reserve.getAsLong();
                if(limit<0||reserved<0||used>limit||count>limit-used||free<reserved||count>free-reserved)throw new StorageFailure();
                // Charge before IO. A short/failed write remains a partial artifact, never a published recording.
                used+=count;output.write(buffer,off,count);bytes+=count;
            }
            public void publish()throws IOException{
                current();if(bytes<376||bytes%188!=0||(finished&&!synced))throw new StorageFailure();
                if(!finished){output.flush();output.getFD().sync();synced=true;close();}
                if(ready.exists()||!part.renameTo(ready))throw new StorageFailure();published=true;
            }
            public void unpublish()throws IOException{if(published){if(part.exists()||!ready.renameTo(part))throw new StorageFailure();published=false;}}
            @Override public void close()throws IOException{if(!finished){finished=true;output.close();}}
        }
        @Override public void close()throws IOException{
            if(closed)return;closed=true;try{if(writer!=null)writer.close();}finally{try{lease.release();}finally{lockHandle.close();}}
        }
    }
}
