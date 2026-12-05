package app.lunatv.player.data;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class SecretCipherTest {
    static SecretCipher testCipher(){return new SecretCipher(create->new SecretKeySpec(new byte[32],"AES"));}
    @Test public void roundTripUsesFreshIv(){
        SecretCipher c=testCipher();
        byte[] a=c.seal("scope","secret"),b=c.seal("scope","secret");
        assertFalse(Arrays.equals(a,b));assertEquals("secret",c.open("scope",a));assertEquals("secret",c.open("scope",b));
    }
    @Test public void detectsTamperingAndCrossRecordSwap(){
        SecretCipher c=testCipher();byte[] a=c.seal("first","secret");
        assertThrows(SecretStorageException.class,()->c.open("second",a));
        a[a.length-1]^=1;assertThrows(SecretStorageException.class,()->c.open("first",a));
    }
    @Test public void missingKeyDoesNotRequestCreationOnRead(){
        SecretCipher c=new SecretCipher(create->{assertFalse(create);throw new GeneralSecurityException();});
        assertThrows(SecretStorageException.class,()->c.open("scope",testCipher().seal("scope","secret")));
    }
    @Test public void rejectsUnknownEnvelope(){
        SecretCipher c=testCipher();assertThrows(SecretStorageException.class,()->c.open("scope",new byte[5]));
        byte[] a=c.seal("scope","value");a[0]=2;assertThrows(SecretStorageException.class,()->c.open("scope",a));
    }
    private static SecretCipher counted(java.util.concurrent.atomic.AtomicInteger count){return new SecretCipher(create->new SecretKeySpec(new byte[32],"AES"),()->{count.incrementAndGet();return javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");});}
    @Test public void bulkReaderAuthenticatesIndependentRecordsWithOneEngine(){java.util.concurrent.atomic.AtomicInteger count=new java.util.concurrent.atomic.AtomicInteger();SecretCipher c=counted(count),writer=testCipher();try(SecretCipher.Reader reader=c.reader()){for(int i=0;i<256;i++)assertEquals("value-"+i,reader.open("scope-"+i,writer.seal("scope-"+i,"value-"+i)));assertEquals(1,count.get());}}
    @Test public void readerRejectsSwappedAndDamagedRecordsThenCanReadFreshly()throws Exception{SecretCipher writer=testCipher();byte[] valid=writer.seal("scope","value"),damaged=valid.clone();damaged[damaged.length-1]^=1;SecretCipher c=counted(new java.util.concurrent.atomic.AtomicInteger());try(SecretCipher.Reader reader=c.reader()){assertEquals("value",reader.open("scope",valid));assertThrows(SecretStorageException.class,()->reader.open("other",valid));assertEquals("value",reader.open("scope",valid));assertThrows(SecretStorageException.class,()->reader.open("scope",damaged));assertEquals("value",reader.open("scope",valid));assertThrows(SecretStorageException.class,()->reader.open("scope",new byte[5]));assertEquals("value",reader.open("scope",valid));}}
    @Test public void readerChecksCurrentKeyOnEveryRecordAndNeverCreatesIt(){java.util.concurrent.atomic.AtomicReference<javax.crypto.SecretKey> key=new java.util.concurrent.atomic.AtomicReference<>(new SecretKeySpec(new byte[32],"AES"));SecretCipher c=new SecretCipher(create->{assertFalse(create);if(key.get()==null)throw new GeneralSecurityException();return key.get();});byte[] envelope=testCipher().seal("scope","value");try(SecretCipher.Reader reader=c.reader()){assertEquals("value",reader.open("scope",envelope));key.set(null);assertThrows(SecretStorageException.class,()->reader.open("scope",envelope));key.set(new SecretKeySpec(new byte[32],"AES"));assertEquals("value",reader.open("scope",envelope));}}
    @Test public void concurrentReadersDoNotShareCipherState()throws Exception{java.util.concurrent.atomic.AtomicInteger count=new java.util.concurrent.atomic.AtomicInteger();SecretCipher c=counted(count);byte[] a=testCipher().seal("a","one"),b=testCipher().seal("b","two");java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);java.util.concurrent.CyclicBarrier barrier=new java.util.concurrent.CyclicBarrier(2);try{java.util.List<java.util.concurrent.Future<?>> work=new java.util.ArrayList<>();for(int n=0;n<2;n++){final int index=n;work.add(pool.submit(()->{try(SecretCipher.Reader reader=c.reader()){barrier.await(5,java.util.concurrent.TimeUnit.SECONDS);for(int i=0;i<128;i++)assertEquals(index==0?"one":"two",reader.open(index==0?"a":"b",index==0?a:b));}catch(Exception failure){throw new AssertionError(failure);}}));}for(java.util.concurrent.Future<?> future:work)future.get(10,java.util.concurrent.TimeUnit.SECONDS);assertEquals(2,count.get());}finally{pool.shutdownNow();}}
    @Test public void readerRejectsForeignThreadAndUseAfterClose()throws Exception{SecretCipher c=testCipher();byte[] envelope=c.seal("scope","value");SecretCipher.Reader reader=c.reader();java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();try{worker.submit(()->{assertThrows(IllegalStateException.class,()->reader.open("scope",envelope));assertThrows(IllegalStateException.class,reader::close);}).get(5,java.util.concurrent.TimeUnit.SECONDS);assertEquals("value",reader.open("scope",envelope));reader.close();assertThrows(IllegalStateException.class,()->reader.open("scope",envelope));}finally{reader.close();worker.shutdownNow();}}
}
