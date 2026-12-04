package app.lunatv.player.data;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.junit.Test;
import static org.junit.Assert.*;
public class BackupFileTest {
    private static char[] password(){return "Пароль-копии-123".toCharArray();}
    private static BackupFile fast(){return new BackupFile((p,s)->PinHash.deriveUtf8(p,s,2));}
    @Test public void portableRoundTripHasFreshSaltIvAndNoPlaintext(){byte[] plain="secret-provider-password".getBytes(StandardCharsets.UTF_8);BackupFile file=fast();byte[] a=file.seal(plain,password()),b=file.seal(plain,password());assertFalse(Arrays.equals(a,b));assertArrayEquals(plain,file.open(a,password()));assertFalse(new String(a,StandardCharsets.ISO_8859_1).contains("secret-provider-password"));assertEquals(plain.length+BackupFile.HEADER+16,a.length);}
    @Test public void wrongPasswordAndEveryEnvelopeRegionRejectsTamper(){BackupFile codec=fast();byte[] file=codec.seal(new byte[]{1,2,3},password());assertThrows(SecretStorageException.class,()->codec.open(file,"wrong-password-123".toCharArray()));for(int at:new int[]{0,7,8,23,24,35,36,file.length-1}){byte[] changed=file.clone();changed[at]^=1;assertThrows(RuntimeException.class,()->codec.open(changed,password()));}assertThrows(RuntimeException.class,()->codec.open(Arrays.copyOf(file,file.length-1),password()));}
    @Test public void invalidSizesVersionsAndPasswordsAreRejectedBeforeKdf(){AtomicInteger calls=new AtomicInteger();BackupFile codec=new BackupFile((p,s)->{calls.incrementAndGet();return new byte[32];});assertThrows(IllegalArgumentException.class,()->codec.open(new byte[BackupFile.MAX_FILE+1],password()));assertThrows(IllegalArgumentException.class,()->codec.open(new byte[52],password()));assertThrows(IllegalArgumentException.class,()->codec.seal(new byte[0],"short".toCharArray()));assertThrows(IllegalArgumentException.class,()->codec.seal(new byte[BackupFile.MAX_PAYLOAD+1],password()));assertEquals(0,calls.get());}
    @Test public void boundedReaderHandlesZeroProgressAndRejectsOversizedInput()throws Exception{byte[] file=fast().seal(new byte[]{1},password());InputStream input=new ByteArrayInputStream(file){boolean zero=true;public int read(byte[] b,int off,int len){if(zero){zero=false;return 0;}return super.read(b,off,len);}};assertArrayEquals(file,BackupFile.read(input));assertThrows(IOException.class,()->BackupFile.read(new ByteArrayInputStream(new byte[BackupFile.MAX_FILE+1])));assertThrows(IOException.class,()->BackupFile.read(null));}
    @Test public void productionUtf8KdfMatchesIndependentJdkImplementation()throws Exception{char[] password=password();byte[] salt="synthetic-salt-16".getBytes(StandardCharsets.UTF_8);PBEKeySpec spec=new PBEKeySpec(password,salt,PinHash.ROUNDS,256);try{assertArrayEquals(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(),PinHash.deriveUtf8(password,salt,PinHash.ROUNDS));}finally{spec.clearPassword();Arrays.fill(password,'\0');}assertThrows(IllegalArgumentException.class,()->PinHash.deriveUtf8(new char[]{(char)0xd800},salt,2));}
    @Test public void cancelledKdfCannotPublishOrReturnPlaintext(){
        byte[] file=fast().seal(new byte[]{1,2,3},password());
        for(boolean write:new boolean[]{true,false}){
            byte[] key=new byte[32];Arrays.fill(key,(byte)7);
            BackupFile cancelled=new BackupFile((p,s)->{Thread.currentThread().interrupt();return key;});
            try{assertThrows(java.util.concurrent.CancellationException.class,()->{if(write)cancelled.seal(new byte[]{1},password());else cancelled.open(file,password());});}
            finally{Thread.interrupted();}
            assertArrayEquals(new byte[32],key);
        }
    }
    @Test public void cancelledReaderDoesNotReturnEvenWhenProviderReturnsEof(){
        InputStream input=new ByteArrayInputStream(new byte[0]){
            public int read(byte[] b,int off,int len){Thread.currentThread().interrupt();return -1;}
        };
        try{assertThrows(java.util.concurrent.CancellationException.class,()->BackupFile.read(input));}
        finally{Thread.interrupted();}
    }


    @Test public void exactPayloadAndFileLimitsRoundTrip()throws Exception{
        BackupFile codec=fast();
        byte[] plain=new byte[BackupFile.MAX_PAYLOAD];
        new Random(27).nextBytes(plain);
        byte[] file=codec.seal(plain,password());
        assertEquals(BackupFile.MAX_FILE,file.length);
        assertArrayEquals(plain,codec.open(file,password()));
        assertArrayEquals(file,BackupFile.read(new ByteArrayInputStream(file)));
        assertArrayEquals(new byte[0],codec.open(codec.seal(new byte[0],password()),password()));
    }
    @Test public void preInterruptedOperationsDoNotEnterKdf(){
        BackupFile codec=new BackupFile((p,s)->{throw new AssertionError("KDF must not run");});
        byte[] file=fast().seal(new byte[]{1},password());
        Thread.currentThread().interrupt();
        try{
            assertThrows(java.util.concurrent.CancellationException.class,()->codec.seal(new byte[0],password()));
            assertThrows(java.util.concurrent.CancellationException.class,()->codec.open(file,password()));
            assertThrows(java.util.concurrent.CancellationException.class,()->BackupFile.read(new ByteArrayInputStream(file)));
        }finally{Thread.interrupted();}
    }
}
