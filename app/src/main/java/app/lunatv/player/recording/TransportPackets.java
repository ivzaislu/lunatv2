package app.lunatv.player.recording;
import java.io.IOException;
/** Structural TS validation, not a decoder or proof of valid elementary media. */
public final class TransportPackets {
    public static final int SIZE=188;
    private TransportPackets(){}
    public static final class Unsupported extends IOException {public Unsupported(){super("Unsupported recording transport");}}
    public static void validate(byte[] bytes,int off,int count)throws Unsupported{
        if(off<0||count<0||off>bytes.length-count||count%SIZE!=0)throw new Unsupported();
        for(int p=off;p<off+count;p+=SIZE){
            int control=(bytes[p+3]>>4)&3;
            if((bytes[p]&255)!=0x47||(bytes[p+1]&0x80)!=0||(bytes[p+3]&0xC0)!=0||control==0)throw new Unsupported();
            if(control==2&&(bytes[p+4]&255)!=183||control==3&&(bytes[p+4]&255)>182)throw new Unsupported();
        }
    }
}
