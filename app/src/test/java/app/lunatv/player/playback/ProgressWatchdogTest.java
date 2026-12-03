package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
import static app.lunatv.player.playback.ProgressWatchdog.Mode.*;
import static app.lunatv.player.playback.ProgressWatchdog.Decision.*;
public class ProgressWatchdogTest {
    @Test public void waitingHasBoundedTimeout(){
        ProgressWatchdog w=new ProgressWatchdog();
        assertEquals(NONE,w.sample(0,WAITING,0));assertEquals(NONE,w.sample(24999,WAITING,0));
        assertEquals(RECOVER,w.sample(25000,WAITING,0));
    }
    @Test public void detectsFrozenPositionWhilePlaying(){
        ProgressWatchdog w=new ProgressWatchdog();
        w.sample(1000,PLAYING,100);w.sample(2000,PLAYING,1100);
        assertEquals(NONE,w.sample(13999,PLAYING,1100));
        assertEquals(RECOVER,w.sample(14000,PLAYING,1100));
    }
    @Test public void stableOnlyAfterContinuousProgress(){
        ProgressWatchdog w=new ProgressWatchdog();
        for(int i=0;i<30;i++)assertEquals(NONE,w.sample(i*1000L,PLAYING,i*1000L));
        assertEquals(STABLE,w.sample(30000,PLAYING,30000));
        assertEquals(NONE,w.sample(31000,PLAYING,31000));
    }
    @Test public void pauseAndZapResetTimers(){
        ProgressWatchdog w=new ProgressWatchdog();
        w.sample(0,WAITING,0);w.sample(24000,INACTIVE,0);
        assertEquals(NONE,w.sample(50000,WAITING,0));
        w.reset();assertEquals(NONE,w.sample(90000,WAITING,0));
    }
    @Test public void gapsInterruptStability(){
        ProgressWatchdog w=new ProgressWatchdog();
        for(int i=0;i<25;i++)w.sample(i*1000L,PLAYING,i*1000L);
        w.sample(28000,PLAYING,24000);
        for(int i=29;i<55;i++)assertEquals(NONE,w.sample(i*1000L,PLAYING,i*1000L));
    }
}
