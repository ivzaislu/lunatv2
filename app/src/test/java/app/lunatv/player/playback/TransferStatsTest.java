package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class TransferStatsTest {
    @Test public void actualPayloadAndStartupWindow(){
        TransferStats s=new TransferStats(0);s.add(200,1000);s.add(700,1000);
        assertEquals(-1,s.read(900).bitsPerSecond);
        assertEquals(16000,s.read(1000).bitsPerSecond);
        assertEquals(2000,s.read(1000).totalBytes);
    }
    @Test public void idleWindowExpiresButTotalRemains(){
        TransferStats s=new TransferStats(0);s.add(200,5000);
        assertEquals(0,s.read(6000).bitsPerSecond);assertEquals(5000,s.read(6000).totalBytes);
    }
    @Test public void attemptIsolationAndInvalidBytes(){
        TransferStats a=new TransferStats(1000),b=new TransferStats(2000);
        a.add(2000,4000);a.add(900,200);a.add(2100,-2);
        b.add(2200,100);
        assertEquals(4000,a.read(3000).totalBytes);assertEquals(100,b.read(3000).totalBytes);
    }
    @Test public void rollingWindowDoesNotRetainOldBuckets(){
        TransferStats s=new TransferStats(0);
        for(int i=0;i<10;i++)s.add(i*1000L+200,1000);
        assertEquals(10000,s.read(9500).totalBytes);
        assertEquals(8889,s.read(9500).bitsPerSecond);
    }
}
