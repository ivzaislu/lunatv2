package app.lunatv.player.data;
import java.io.*;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
/** Portable, password-encrypted backup envelope. Fixed KDF cost; the complete header is authenticated. */
public final class BackupFile {
    public static final int MAX_PAYLOAD=1024*1024,HEADER=36,MAX_FILE=MAX_PAYLOAD+HEADER+16;
    private static final byte[] MAGIC={'L','U','N','A','B','K','P',1};
    interface Kdf {byte[] derive(char[] password,byte[] salt);}
    private final Kdf kdf;
    public BackupFile(){this((password,salt)->PinHash.deriveUtf8(password,salt,PinHash.ROUNDS));}
    BackupFile(Kdf kdf){this.kdf=kdf;}
    private static void interrupted(){if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();}
    public static boolean validPassword(char[] password){return password!=null&&password.length>=12&&password.length<=128;}
    public byte[] seal(byte[] plaintext,char[] password){
        if(!validPassword(password)||plaintext==null||plaintext.length>MAX_PAYLOAD)throw new IllegalArgumentException();byte[] header=new byte[HEADER],key=null;System.arraycopy(MAGIC,0,header,0,8);byte[] random=new byte[28];new SecureRandom().nextBytes(random);System.arraycopy(random,0,header,8,28);Arrays.fill(random,(byte)0);
        try{interrupted();key=kdf.derive(password,Arrays.copyOfRange(header,8,24));interrupted();Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,Arrays.copyOfRange(header,24,36)));cipher.updateAAD(header);byte[] encrypted=cipher.doFinal(plaintext);interrupted();byte[] out=Arrays.copyOf(header,HEADER+encrypted.length);System.arraycopy(encrypted,0,out,HEADER,encrypted.length);return out;}catch(GeneralSecurityException unavailable){throw new SecretStorageException();}finally{if(key!=null)Arrays.fill(key,(byte)0);}
    }
    public byte[] open(byte[] file,char[] password){
        if(!validPassword(password)||file==null||file.length<HEADER+16||file.length>MAX_FILE||!Arrays.equals(MAGIC,Arrays.copyOf(file,8)))throw new IllegalArgumentException();byte[] header=Arrays.copyOf(file,HEADER),key=null;
        try{interrupted();key=kdf.derive(password,Arrays.copyOfRange(header,8,24));interrupted();Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,Arrays.copyOfRange(header,24,36)));cipher.updateAAD(header);byte[] plaintext=cipher.doFinal(file,HEADER,file.length-HEADER);if(Thread.currentThread().isInterrupted()){Arrays.fill(plaintext,(byte)0);interrupted();}return plaintext;}catch(GeneralSecurityException unavailable){throw new SecretStorageException();}finally{if(key!=null)Arrays.fill(key,(byte)0);}
    }
    public static byte[] read(InputStream input)throws IOException{
        if(input==null)throw new IOException();ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int total=0;
        try{while(true){interrupted();int n=input.read(buffer);interrupted();if(n<0)break;
            if(n==0){int one=input.read();interrupted();if(one<0)break;if(total>=MAX_FILE)throw new IOException();out.write(one);total++;}
            else{if(n>MAX_FILE-total)throw new IOException();total+=n;out.write(buffer,0,n);}
        }return out.toByteArray();}finally{Arrays.fill(buffer,(byte)0);}
    }
}
