package app.lunatv.player.data;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
/** PBKDF2-HMAC-SHA256, one 256-bit block, using Mac available on minSdk24. */
public final class PinHash {
    public static final int ROUNDS=600000;
    private PinHash(){}
    public static byte[] derive(char[] pin,byte[] salt,int rounds){
        if(pin==null||salt==null||rounds<1)throw new IllegalArgumentException();byte[] password=new byte[pin.length],u=null,result=null;
        try{for(int i=0;i<pin.length;i++){if(pin[i]>127)throw new IllegalArgumentException();password[i]=(byte)pin[i];}Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(password,"HmacSHA256"));mac.update(salt);u=mac.doFinal(new byte[]{0,0,0,1});result=u.clone();for(int i=1;i<rounds;i++){if((i&4095)==0&&Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();byte[] next=mac.doFinal(u);Arrays.fill(u,(byte)0);u=next;for(int j=0;j<result.length;j++)result[j]^=u[j];}return result;
        }catch(GeneralSecurityException unavailable){if(result!=null)Arrays.fill(result,(byte)0);throw new SecretStorageException();}catch(RuntimeException cancelled){if(result!=null)Arrays.fill(result,(byte)0);throw cancelled;}finally{Arrays.fill(password,(byte)0);if(u!=null)Arrays.fill(u,(byte)0);}
    }
}
