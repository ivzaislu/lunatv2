package app.lunatv.player.data;
import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.junit.Test;
import static org.junit.Assert.*;
public class PinHashTest {
    private static String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return s.toString();}
    @Test public void matchesPublishedSha256Pbkdf2Vectors(){assertEquals("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",hex(PinHash.derive("password".toCharArray(),"salt".getBytes(StandardCharsets.US_ASCII),1)));assertEquals("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",hex(PinHash.derive("password".toCharArray(),"salt".getBytes(StandardCharsets.US_ASCII),2)));}
    @Test public void productionWorkFactorMatchesIndependentJceFactory()throws Exception{char[] pin="123456".toCharArray();byte[] salt="synthetic-salt16".getBytes(StandardCharsets.US_ASCII);PBEKeySpec spec=new PBEKeySpec(pin,salt,PinHash.ROUNDS,256);try{assertArrayEquals(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(),PinHash.derive(pin,salt,PinHash.ROUNDS));}finally{spec.clearPassword();}}
    @Test public void interruptedDerivationDoesNotProduceVerifier(){Thread.currentThread().interrupt();try{assertThrows(java.util.concurrent.CancellationException.class,()->PinHash.derive("1234".toCharArray(),new byte[16],10000));}finally{Thread.interrupted();}}
}
