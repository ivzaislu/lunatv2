package app.lunatv.player.data;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class BackupJsonTextTest {
    @Test public void rejectsLiteralNulAtEveryByteBoundary() {
        byte[] valid="{\"name\":\"Канал 中文\"}".getBytes(StandardCharsets.UTF_8);
        for(int at=0;at<=valid.length;at++){
            byte[] data=new byte[valid.length+1];
            System.arraycopy(valid,0,data,0,at);
            System.arraycopy(valid,at,data,at+1,valid.length-at);
            assertThrows(IllegalArgumentException.class,()->BackupJsonText.decode(data));
        }
    }
    @Test public void validUtf8AndEscapedNulRemainUnchanged() throws Exception {
        String text="{\"name\":\"Канал 中文 \\u0000\"}";
        assertEquals(text,BackupJsonText.decode(text.getBytes(StandardCharsets.UTF_8)));
    }
    @Test public void malformedUtf8StillFails() {
        for(byte[] malformed:new byte[][]{{(byte)0xff},{(byte)0xc0,(byte)0x80},{(byte)0xe2,(byte)0x82}}){
            assertThrows(CharacterCodingException.class,()->BackupJsonText.decode(malformed));
        }
    }
}
