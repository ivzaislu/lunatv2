package app.lunatv.player.data;

import app.lunatv.player.model.EpgSource;
import app.lunatv.player.model.EpgChannel;
import app.lunatv.player.model.EpgProgramme;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;
import org.junit.Test;
import static org.junit.Assert.*;

public class EpgUpdatePolicyTest {
    private static final XmltvParser.Sink SINK=new XmltvParser.Sink(){
        public void channel(EpgChannel c){}
        public void programme(EpgProgramme p){}
    };
    @Test public void intervalUsesLastSuccessAndHandlesClockRollback(){
        long now=36000000L;
        EpgSource fresh=new EpgSource("a","A","https://example.test",true,0,0,now);
        assertFalse(EpgUpdatePolicy.due(fresh,now+3599999,1));
        assertTrue(EpgUpdatePolicy.due(fresh,now+3600000,1));
        assertTrue(EpgUpdatePolicy.due(fresh,now-1,1));
        assertFalse(EpgUpdatePolicy.due(fresh,now+3600000,0));
    }
    @Test public void decodedLimitAppliesAfterGzip(){
        byte[] xml=("<tv><!--"+new String(new char[1000]).replace('\0','x')+"--></tv>").getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(GZIPOutputStream gzip=new GZIPOutputStream(out)){gzip.write(xml);}
        catch(java.io.IOException e){throw new AssertionError(e);}
        assertTrue(out.size()<100);
        assertThrows(java.io.IOException.class,()->XmltvParser.parse(new ByteArrayInputStream(out.toByteArray()),SINK,100));
    }
    @Test public void retryPolicyIsBounded(){
        assertTrue(EpgUpdatePolicy.retryable(new SourceException(SourceException.Kind.NETWORK)));
        assertTrue(EpgUpdatePolicy.retryable(new SourceException(SourceException.Kind.HTTP,503)));
        assertFalse(EpgUpdatePolicy.retryable(new SourceException(SourceException.Kind.HTTP,404)));
        assertFalse(EpgUpdatePolicy.retryable(new SourceException(SourceException.Kind.CANCELLED)));
        assertEquals(-1,EpgUpdatePolicy.retryDelay(2));
    }
}
