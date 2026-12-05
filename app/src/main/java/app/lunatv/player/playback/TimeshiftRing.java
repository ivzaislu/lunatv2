package app.lunatv.player.playback;

import java.io.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Ephemeral segment storage. IO belongs on a worker; no URLs, credentials or provider commands are stored. */
public final class TimeshiftRing implements Closeable {
    public static final class CapacityException extends IOException {
        CapacityException(String message){super(message);}
    }
    public static final class Segment {
        public final long startMs,endMs,bytes;
        Segment(long start,long end,long bytes){startMs=start;endMs=end;this.bytes=bytes;}
    }
    private static final class Entry {
        final File file;final Segment segment;int readers;boolean retired;
        Entry(File file,long start,long end,long bytes){this.file=file;segment=new Segment(start,end,bytes);}
    }
    private final File directory;
    private final TimeshiftLimits limits;
    private final Deque<Entry> entries=new ArrayDeque<>();
    private final Set<Entry> retired=new HashSet<>();
    private final Map<File,Long> debris=new HashMap<>();
    private long generation=1,used,reserved,sequence;
    private boolean closed,writing;
    public TimeshiftRing(File root,TimeshiftLimits limits)throws IOException{
        this.limits=Objects.requireNonNull(limits);
        File base=root.getCanonicalFile();if(!base.isDirectory()&&!base.mkdirs())throw new IOException("Time-shift directory unavailable");
        File folder=new File(base,"session-"+UUID.randomUUID());
        if(!folder.mkdir())throw new IOException("Cannot create time-shift session");
        directory=folder.getCanonicalFile();if(!base.equals(directory.getParentFile()))throw new IOException("Invalid time-shift directory");
    }
    public synchronized long generation(){return generation;}
    public synchronized long bytes(){return used+reserved;}
    public synchronized List<Segment> snapshot(){List<Segment> out=new ArrayList<>();if(closed)return Collections.unmodifiableList(out);for(Entry e:entries)out.add(e.segment);return Collections.unmodifiableList(out);}
    /** Status reads need only the two endpoints, not a copy of every segment. */
    synchronized long[] bounds(){
        return closed||entries.isEmpty()?new long[]{0,0}:new long[]{entries.getFirst().segment.startMs,entries.getLast().segment.endMs};
    }
    private void current(long expected)throws IOException{if(closed||expected!=generation)throw new IOException("Retired time-shift session");}
    private void delete(Entry entry)throws IOException{
        if(entry.file.exists()&&!entry.file.delete()){closed=true;throw new IOException("Cannot evict time-shift segment");}
        used-=entry.segment.bytes;
    }
    private void reserve(long expected,long size,long start,long end)throws IOException{
        current(expected);
        if(writing)throw new IOException("Time-shift writer already active");
        if(size<1||size>limits.segmentBytes||start<0||end<=start||end-start>limits.windowMs)throw new IOException("Invalid time-shift segment");
        if(!entries.isEmpty()&&start<entries.getLast().segment.endMs)throw new IOException("Non-monotonic time-shift segment");
        long usable=directory.getUsableSpace();if(usable<limits.freeReserveBytes||size>usable-limits.freeReserveBytes)throw new IOException("Insufficient time-shift disk space");
        long earliest=Math.max(0,end-limits.windowMs);
        while(!entries.isEmpty()&&(used>limits.bytes-size||entries.size()+retired.size()>=limits.segments||entries.getFirst().segment.startMs<earliest)){
            Entry oldest=entries.getFirst();if(oldest.readers>0)throw new CapacityException("Time-shift reader pins retention boundary");
            delete(oldest);entries.removeFirst();
        }
        if(used>limits.bytes-size)throw new CapacityException("Retired time-shift reader consumes budget");
        if(entries.size()+retired.size()>=limits.segments)throw new CapacityException("Retired readers consume segment budget");
        writing=true;reserved=size;
    }
    /** Copies exactly size bytes; does not close or read beyond the caller-owned input. */
    public void append(long expected,InputStream input,long size,long start,long end)throws IOException{
        append(expected,input,size,start,end,()->true);
    }
    void append(long expected,InputStream input,long size,long start,long end,BooleanSupplier valid)throws IOException{
        append(expected,input,size,start,end,valid,false);
    }
    /** Unknown-length network bodies grow their disk reservation as bytes arrive, never in RAM. */
    void appendUnknown(long expected,InputStream input,long maxBytes,long start,long end,BooleanSupplier valid)throws IOException{
        append(expected,input,maxBytes,start,end,valid,true);
    }
    private void grow(long expected,long size,BooleanSupplier valid)throws IOException{
        current(expected);if(!valid.getAsBoolean())throw new InterruptedIOException("Time-shift producer retired");
        long extra=Math.max(0,size-reserved),usable=directory.getUsableSpace();
        if(usable<limits.freeReserveBytes||extra>usable-limits.freeReserveBytes)throw new IOException("Insufficient time-shift disk space");
        while(!entries.isEmpty()&&used>limits.bytes-size){
            Entry oldest=entries.getFirst();if(oldest.readers>0)throw new CapacityException("Time-shift reader pins retention boundary");
            delete(oldest);entries.removeFirst();
        }
        if(used>limits.bytes-size)throw new CapacityException("Retired time-shift reader consumes budget");
        reserved=size;
    }
    private void append(long expected,InputStream input,long size,long start,long end,BooleanSupplier valid,boolean unknown)throws IOException{
        Objects.requireNonNull(input);final File partial,ready;
        synchronized(this){
            if(!valid.getAsBoolean())throw new InterruptedIOException("Time-shift producer retired");
            if(size<1||size>limits.segmentBytes)throw new IOException("Invalid time-shift segment limit");
            reserve(expected,unknown?1:size,start,end);long id=++sequence;
            if(unknown)reserved=0;
            partial=new File(directory,id+".part");ready=new File(directory,id+".seg");
        }
        boolean committed=false;
        long written=0;
        try{
            if(!partial.createNewFile())throw new IOException("Time-shift staging collision");
            try(OutputStream output=new FileOutputStream(partial)){
                byte[] buffer=new byte[32768];long left=size;
                while(left>0||unknown){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Time-shift write cancelled");
                    if(!valid.getAsBoolean())throw new InterruptedIOException("Time-shift producer retired");
                    synchronized(this){current(expected);}
                    if(left==0){if(input.read()!=-1)throw new IOException("Time-shift segment exceeds limit");break;}
                    int n=input.read(buffer,0,(int)Math.min(buffer.length,left));
                    if(n<0){if(unknown)break;throw new EOFException("Incomplete time-shift segment");}
                    if(n==0){int one=input.read();if(one<0){if(unknown)break;throw new EOFException("Incomplete time-shift segment");}buffer[0]=(byte)one;n=1;}
                    if(unknown)synchronized(this){grow(expected,written+n,valid);}
                    output.write(buffer,0,n);left-=n;written+=n;
                }
            }
            synchronized(this){
                current(expected);
                if(!valid.getAsBoolean())throw new InterruptedIOException("Time-shift producer retired");
                if(written==0)throw new EOFException("Empty time-shift segment");
                if(!partial.renameTo(ready))throw new IOException("Cannot publish time-shift segment");
                entries.addLast(new Entry(ready,start,end,written));used+=written;reserved=0;committed=true;
            }
        }finally{
            synchronized(this){
                if(!committed){retainFailedDelete(partial);retainFailedDelete(ready);}
                reserved=0;writing=false;removeEmptyDirectory();
            }
        }
    }
    private void retainFailedDelete(File file){
        if(file.exists()&&!file.delete()){closed=true;if(!debris.containsKey(file)){long size=file.length();debris.put(file,size);used+=size;}}
    }
    public final class Reader extends InputStream {
        private final Entry entry;private final InputStream input;private boolean finished;
        Reader(Entry entry,InputStream input){this.entry=entry;this.input=input;}
        public Segment segment(){return entry.segment;}
        @Override public int read()throws IOException{return input.read();}
        @Override public int read(byte[] b,int offset,int size)throws IOException{return input.read(b,offset,size);}
        @Override public void close()throws IOException{
            synchronized(TimeshiftRing.this){
                if(finished)return;finished=true;
                try{input.close();}finally{entry.readers--;if(entry.retired&&entry.readers==0){delete(entry);retired.remove(entry);}removeEmptyDirectory();}
            }
        }
    }
    public synchronized Reader open(long expected,long position)throws IOException{
        current(expected);
        for(Entry entry:entries)if(entry.segment.startMs<=position&&position<entry.segment.endMs){
            InputStream input=new FileInputStream(entry.file);entry.readers++;return new Reader(entry,input);
        }
        throw new IOException("Position outside available time-shift segments");
    }
    /** Pins a coherent finite range without opening a file descriptor for every segment. */
    public synchronized Snapshot retain(long expected)throws IOException{
        return retain(expected,0);
    }
    public synchronized Snapshot retain(long expected,long fromMs)throws IOException{
        current(expected);if(entries.isEmpty())throw new IOException("Empty time-shift buffer");
        List<Entry> copy=new ArrayList<>();for(Entry entry:entries)if(entry.segment.endMs>fromMs)copy.add(entry);
        if(copy.isEmpty())throw new IOException("Time-shift range no longer available");
        for(Entry entry:copy)entry.readers++;
        return new Snapshot(copy);
    }
    public final class Snapshot implements Closeable {
        private final List<Entry> held;
        private boolean finished;
        private Snapshot(List<Entry> held){this.held=held;}
        public List<Segment> segments(){List<Segment> result=new ArrayList<>();for(Entry e:held)result.add(e.segment);return Collections.unmodifiableList(result);}
        public Reader open(int index)throws IOException{
            synchronized(TimeshiftRing.this){
                if(finished||index<0||index>=held.size())throw new IOException("Retired time-shift snapshot");
                Entry entry=held.get(index);InputStream input=new FileInputStream(entry.file);entry.readers++;return new Reader(entry,input);
            }
        }
        @Override public void close()throws IOException{
            synchronized(TimeshiftRing.this){
                if(!finished){finished=true;for(Entry entry:held)entry.readers--;}
                // Retry a failed removal on subsequent close, without releasing leases twice.
                for(Entry entry:held)if(entry.retired&&entry.readers==0&&retired.contains(entry)){delete(entry);retired.remove(entry);}
                removeEmptyDirectory();
            }
        }
    }
    /** Retire the old channel, while open readers keep only their own immutable file alive. */
    public synchronized long reset()throws IOException{
        if(closed)throw new IOException("Time-shift buffer closed");generation++;
        while(!entries.isEmpty()){
            Entry entry=entries.getFirst();if(entry.readers>0){entry.retired=true;retired.add(entry);}else delete(entry);
            entries.removeFirst();
        }
        return generation;
    }
    private void removeEmptyDirectory(){if(closed&&!writing&&entries.isEmpty()&&retired.isEmpty()&&debris.isEmpty())directory.delete();}
    @Override public synchronized void close()throws IOException{
        if(!closed){generation++;closed=true;}
        while(!entries.isEmpty()){
            Entry entry=entries.getFirst();if(entry.readers>0){entry.retired=true;retired.add(entry);}else delete(entry);entries.removeFirst();
        }
        Iterator<Entry> old=retired.iterator();while(old.hasNext()){Entry entry=old.next();if(entry.readers==0){delete(entry);old.remove();}}
        Iterator<Map.Entry<File,Long>> files=debris.entrySet().iterator();while(files.hasNext()){Map.Entry<File,Long> file=files.next();if(file.getKey().exists()&&!file.getKey().delete())throw new IOException("Cannot clean time-shift staging file");used-=file.getValue();files.remove();}
        removeEmptyDirectory();
    }
}
