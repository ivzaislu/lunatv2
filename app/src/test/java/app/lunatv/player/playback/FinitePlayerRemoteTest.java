package app.lunatv.player.playback;
import android.view.KeyEvent;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
public class FinitePlayerRemoteTest {
    private static final class Log implements FinitePlayerRemote.Actions {final List<String> commands=new ArrayList<>();public void toggle(){commands.add("toggle");}public void play(){commands.add("play");}public void pause(){commands.add("pause");}public void seekBy(long offset){commands.add("seek:"+offset);}}
    private static KeyEvent event(int action,int key,int repeats,long stamp){return new KeyEvent(stamp,stamp+1,action,key,repeats);}
    @Test public void mapsOnlySupportedKeysToTheirCommands(){Log log=new Log();FinitePlayerRemote remote=new FinitePlayerRemote(log);int[] keys={85,126,127,89,90};for(int i=0;i<keys.length;i++){assertTrue(remote.dispatch(event(KeyEvent.ACTION_DOWN,keys[i],0,i+1),true));assertTrue(remote.dispatch(event(KeyEvent.ACTION_UP,keys[i],0,i+1),true));}assertEquals(Arrays.asList("toggle","play","pause","seek:-30000","seek:30000"),log.commands);}
    @Test public void heldOrDuplicatedDownAndReleaseNeverDuplicateToggle(){Log log=new Log();FinitePlayerRemote remote=new FinitePlayerRemote(log);remote.dispatch(event(0,85,0,10),true);remote.dispatch(event(0,85,0,10),true);remote.dispatch(event(0,85,1,10),true);remote.dispatch(event(1,85,0,10),true);remote.dispatch(event(1,85,0,10),true);assertEquals(Collections.singletonList("toggle"),log.commands);remote.dispatch(event(0,85,0,10),true);assertEquals(2,log.commands.size());}
    @Test public void missingUpAcceptsNewerPressButRejectsOldDownOrUp(){Log log=new Log();FinitePlayerRemote remote=new FinitePlayerRemote(log);remote.dispatch(event(0,85,0,10),true);remote.dispatch(event(0,85,0,20),true);remote.dispatch(event(0,85,0,10),true);remote.dispatch(event(1,85,0,10),true);remote.dispatch(event(0,85,0,20),true);assertEquals(2,log.commands.size());}
    @Test public void orphanRepeatAndMultipleDoNotPerformCommands(){Log log=new Log();FinitePlayerRemote remote=new FinitePlayerRemote(log);assertTrue(remote.dispatch(event(0,85,4,10),true));assertTrue(remote.dispatch(event(KeyEvent.ACTION_MULTIPLE,85,3,10),true));remote.dispatch(event(1,85,0,10),true);assertTrue(log.commands.isEmpty());}
    @Test public void cancellationDoesNotExecuteAndReleasesMatchingHeldPress(){Log log=new Log();FinitePlayerRemote remote=new FinitePlayerRemote(log);KeyEvent canceled=KeyEvent.changeFlags(event(0,85,0,10),KeyEvent.FLAG_CANCELED);remote.dispatch(canceled,true);assertTrue(log.commands.isEmpty());remote.dispatch(event(0,85,0,20),true);remote.dispatch(KeyEvent.changeFlags(event(1,85,0,20),KeyEvent.FLAG_CANCELED),true);remote.dispatch(event(0,85,0,20),true);assertEquals(2,log.commands.size());}
    @Test public void inactiveAndClearedSessionIgnoreHeldContinuation(){Log log=new Log();FinitePlayerRemote remote=new FinitePlayerRemote(log);assertFalse(remote.dispatch(event(0,85,0,10),false));remote.dispatch(event(0,85,1,10),true);assertTrue(log.commands.isEmpty());remote.dispatch(event(0,85,0,20),true);remote.clear();remote.dispatch(event(0,85,2,20),true);remote.dispatch(event(1,85,0,20),true);assertEquals(1,log.commands.size());}
    @Test public void backDpadVolumeHomeAndInfoStayWithPlatform(){Log log=new Log();FinitePlayerRemote remote=new FinitePlayerRemote(log);for(int key:new int[]{KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_HOME,KeyEvent.KEYCODE_VOLUME_UP,KeyEvent.KEYCODE_VOLUME_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_INFO})assertFalse(remote.dispatch(event(0,key,0,1),true));assertTrue(log.commands.isEmpty());}
}
