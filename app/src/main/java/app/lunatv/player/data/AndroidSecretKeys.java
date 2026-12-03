package app.lunatv.player.data;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** App-owned key. A missing decryption key is an error, never a request to replace it. */
final class AndroidSecretKeys implements SecretCipher.Keys {
    private static final String ALIAS="lunatv.catalogue.aes.v1";
    private SecretKey cached;
    @Override public synchronized SecretKey key(boolean create)throws GeneralSecurityException{
        if(cached!=null)return cached;
        try{
            KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
            Key existing=store.getKey(ALIAS,null);
            if(existing instanceof SecretKey){cached=(SecretKey)existing;return cached;}
            if(existing!=null||!create)throw new GeneralSecurityException("Key unavailable");
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
            cached=generator.generateKey();return cached;
        }catch(java.io.IOException ex){throw new GeneralSecurityException("Key store unavailable");}
    }
}
