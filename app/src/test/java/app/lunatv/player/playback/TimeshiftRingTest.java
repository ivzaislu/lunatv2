package app.lunatv.player.playback;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
public class TimeshiftRingTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static InputStream data(){return new ByteArrayInputStream(new byte[]{1,2,3,4});}
    private TimeshiftRing ring()throws Exception{return new TimeshiftRing(temp.newFolder(),new TimeshiftLimits(8,3000,4,0,3));}
    @Test public void evictsOldestByBytesAndTimeButNeverPinnedReader()throws Exception{
        try(TimeshiftRing ring=ring()){
            long g=ring.generation();ring.append(g,data(),4,0,1000);ring.append(g,data(),4,1000,2000);
            try(TimeshiftRing.Reader reader=ring.open(g,500)){assertThrows(IOException.class,()->ring.append(g,data(),4,2000,3000));assertEquals(1,reader.read());assertEquals(8,ring.bytes());}
            ring.append(g,data(),4,2000,3000);assertEquals(1000,ring.snapshot().get(0).startMs);
            assertThrows(IOException.class,()->ring.open(g,500));ring.append(g,data(),4,10000,11000);assertEquals(1,ring.snapshot().size());assertEquals(4,ring.bytes());
        }
    }
    @Test public void resetInvalidatesWriterButKeepsRetiredReaderAccounted()throws Exception{
        try(TimeshiftRing ring=ring()){
            long old=ring.generation();ring.append(old,data(),4,0,1000);TimeshiftRing.Reader reader=ring.open(old,0);
            long next=ring.reset();assertTrue(ring.snapshot().isEmpty());assertEquals(4,ring.bytes());assertThrows(IOException.class,()->ring.open(old,0));
            ring.append(next,data(),4,0,1000);assertEquals(8,ring.bytes());assertEquals(1,reader.read());reader.close();assertEquals(4,ring.bytes());
        }
    }
    @Test public void boundsMatchPublishedSegmentsAfterEvictionResetAndClose()throws Exception{
        try(TimeshiftRing ring=ring()){
            assertArrayEquals(new long[]{0,0},ring.bounds());long g=ring.generation();
            ring.append(g,data(),4,1000,2000);ring.append(g,data(),4,2000,3000);
            assertArrayEquals(new long[]{1000,3000},ring.bounds());
            ring.append(g,data(),4,3000,4000);assertArrayEquals(new long[]{2000,4000},ring.bounds());
            g=ring.reset();assertArrayEquals(new long[]{0,0},ring.bounds());ring.append(g,data(),4,5000,6000);
            assertArrayEquals(new long[]{5000,6000},ring.bounds());ring.close();assertArrayEquals(new long[]{0,0},ring.bounds());
        }
    }
    @Test public void failedCopyNeverPublishesPartialSegment()throws Exception{
        try(TimeshiftRing ring=ring()){
            long g=ring.generation();assertThrows(EOFException.class,()->ring.append(g,new ByteArrayInputStream(new byte[]{1}),4,0,1000));assertTrue(ring.snapshot().isEmpty());assertEquals(0,ring.bytes());
            ring.append(g,data(),4,0,1000);assertThrows(IOException.class,()->ring.append(g,data(),4,999,2000));assertEquals(1,ring.snapshot().size());
        }
    }
    @Test public void resetWhileCopyingDiscardsStaleSegment()throws Exception{
        try(TimeshiftRing ring=ring()){
            CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);AtomicReference<Throwable> error=new AtomicReference<>();long g=ring.generation();
            InputStream blocked=new ByteArrayInputStream(new byte[]{1,2,3,4}){@Override public synchronized int read(byte[] b,int off,int len){entered.countDown();try{if(!release.await(5,TimeUnit.SECONDS))throw new RuntimeException("timeout");}catch(InterruptedException ex){throw new RuntimeException(ex);}return super.read(b,off,len);}};
            Thread writer=new Thread(()->{try{ring.append(g,blocked,4,0,1000);}catch(Throwable ex){error.set(ex);}});writer.start();
            try{assertTrue(entered.await(5,TimeUnit.SECONDS));assertEquals(4,ring.bytes());assertTrue(ring.snapshot().isEmpty());ring.reset();}
            finally{release.countDown();writer.join(5000);}
            assertFalse(writer.isAlive());assertTrue(error.get() instanceof IOException);assertTrue(ring.snapshot().isEmpty());assertEquals(0,ring.bytes());
        }
    }
    @Test public void closeOnlyRemovesOwnedDirectoryAndDoesNotCloseInput()throws Exception{
        File root=temp.newFolder(),sentinel=new File(root,"keep.txt");Files.write(sentinel.toPath(),new byte[]{9});
        final boolean[] closed={false};InputStream input=new ByteArrayInputStream(new byte[]{1,2,3,4,5}){@Override public void close(){closed[0]=true;}};
        TimeshiftRing ring=new TimeshiftRing(root,new TimeshiftLimits(8,3000,4,0,3));ring.append(ring.generation(),input,4,0,1000);assertEquals(5,input.read());assertFalse(closed[0]);ring.close();ring.close();
        assertTrue(sentinel.exists());assertEquals(1,root.listFiles().length);
    }
    @Test public void diskReserveAndSegmentLimitRejectOversubscription()throws Exception{
        try(TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),new TimeshiftLimits(8,3000,4,Long.MAX_VALUE,3))){assertThrows(IOException.class,()->ring.append(ring.generation(),data(),4,0,1000));assertEquals(0,ring.bytes());}
        try(TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),new TimeshiftLimits(8,3000,4,0,1))){long g=ring.generation();ring.append(g,data(),4,0,1000);try(TimeshiftRing.Reader reader=ring.open(g,0)){long next=ring.reset();assertThrows(IOException.class,()->ring.append(next,data(),4,0,1000));}}
    }
    @Test public void unknownLengthCountsActualBytesAndHonoursPinnedQuota()throws Exception{
        try(TimeshiftRing ring=ring()){
            long g=ring.generation();ring.append(g,data(),4,0,1000);
            try(TimeshiftRing.Reader pin=ring.open(g,0)){
                ring.appendUnknown(g,new ByteArrayInputStream(new byte[]{5,6}),4,1000,2000,()->true);assertEquals(6,ring.bytes());
                assertThrows(TimeshiftRing.CapacityException.class,()->ring.appendUnknown(g,data(),4,2000,3000,()->true));assertEquals(6,ring.bytes());assertEquals(2,ring.snapshot().size());
            }
            ring.appendUnknown(g,new ByteArrayInputStream(new byte[]{7}),4,2000,3000,()->true);assertEquals(7,ring.bytes());
        }
    }
    @Test public void resetRejectsUnknownLengthWriteAfterPartialReservation()throws Exception{
        try(TimeshiftRing ring=ring()){
            CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);AtomicReference<Throwable> error=new AtomicReference<>();long g=ring.generation();
            InputStream blocked=new InputStream(){int reads;
                @Override public int read(){return -1;}
                @Override public int read(byte[] b,int off,int len){if(reads++==0){b[off]=1;b[off+1]=2;return 2;}entered.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException ex){throw new RuntimeException(ex);}return -1;}
            };
            Thread writer=new Thread(()->{try{ring.appendUnknown(g,blocked,4,0,1000,()->true);}catch(Throwable ex){error.set(ex);}});writer.start();
            try{assertTrue(entered.await(5,TimeUnit.SECONDS));assertEquals(2,ring.bytes());assertTrue(ring.snapshot().isEmpty());ring.reset();}
            finally{release.countDown();writer.join(5000);}
            assertFalse(writer.isAlive());assertTrue(error.get() instanceof IOException);assertTrue(ring.snapshot().isEmpty());assertEquals(0,ring.bytes());
        }
    }
}
