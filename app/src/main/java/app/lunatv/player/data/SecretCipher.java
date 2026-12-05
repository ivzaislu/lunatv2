package app.lunatv.player.data;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Versioned authenticated envelope: version byte, 12-byte IV, ciphertext and 16-byte tag. */
public final class SecretCipher {
    interface Keys { SecretKey key(boolean create)throws GeneralSecurityException; }
    interface Ciphers { Cipher create() throws GeneralSecurityException; }
    private final Keys keys;private final Ciphers ciphers;
    SecretCipher(Keys keys){this(keys,()->Cipher.getInstance("AES/GCM/NoPadding"));}
    SecretCipher(Keys keys,Ciphers ciphers){this.keys=keys;this.ciphers=ciphers;}
    void requireExistingKey(){
        try{if(keys.key(false)==null)throw new GeneralSecurityException("Key unavailable");}
        catch(GeneralSecurityException|RuntimeException ex){throw new SecretStorageException();}
    }
    public byte[] seal(String scope,String plaintext){
        try{
            Cipher c=ciphers.create();
            c.init(Cipher.ENCRYPT_MODE,keys.key(true));
            byte[] iv=c.getIV();
            if(iv==null||iv.length!=12)throw new GeneralSecurityException("Unexpected IV");
            c.updateAAD(scope.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted=c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out=new byte[13+encrypted.length];out[0]=1;
            System.arraycopy(iv,0,out,1,12);System.arraycopy(encrypted,0,out,13,encrypted.length);
            return out;
        }catch(GeneralSecurityException|RuntimeException ex){throw new SecretStorageException();}
    }
    public String open(String scope,byte[] envelope){
        try(Reader reader=reader()){return reader.open(scope,envelope);}
    }
    /** One worker's bounded read operation; no shared cipher or plaintext cache. */
    Reader reader(){return new Reader();}
    final class Reader implements AutoCloseable {
        private final Thread owner=Thread.currentThread();private Cipher cipher;private boolean closed;
        String open(String scope,byte[] envelope){
            if(closed||Thread.currentThread()!=owner)throw new IllegalStateException("Reader is not active on its owner thread");
            if(envelope==null||envelope.length<29||envelope[0]!=1){cipher=null;throw new SecretStorageException();}
            try{
                if(cipher==null)cipher=ciphers.create();
                // Reinitialize for every record, including its IV, current key and AAD.
                cipher.init(Cipher.DECRYPT_MODE,keys.key(false),new GCMParameterSpec(128,Arrays.copyOfRange(envelope,1,13)));
                cipher.updateAAD(scope.getBytes(StandardCharsets.UTF_8));
                return new String(cipher.doFinal(envelope,13,envelope.length-13),StandardCharsets.UTF_8);
            }catch(GeneralSecurityException|RuntimeException ex){cipher=null;throw new SecretStorageException();}
        }
        @Override public void close(){if(Thread.currentThread()!=owner)throw new IllegalStateException("Reader belongs to another thread");cipher=null;closed=true;}
    }
    static String scope(String kind,String source,String key){
        return kind.length()+":"+kind+source.length()+":"+source+key.length()+":"+key;
    }
}
