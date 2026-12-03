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
}
