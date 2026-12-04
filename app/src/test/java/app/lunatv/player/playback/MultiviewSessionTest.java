package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class MultiviewSessionTest {
    @Test public void onlySelectedPaneOwnsAudioAndDuplicateDoesNotReplaceIt(){
        MultiviewSession s=new MultiviewSession();MultiviewSession.Ref a=new MultiviewSession.Ref("source","a"),b=new MultiviewSession.Ref("source","b");
        assertTrue(s.put(0,a));assertTrue(s.put(1,b));s.start();assertTrue(s.audio(0));assertFalse(s.audio(1));s.select(1);assertFalse(s.audio(0));assertTrue(s.audio(1));
        long version=s.version(1);assertFalse(s.put(1,new MultiviewSession.Ref("source","a")));assertEquals(b,s.ref(1));assertEquals(version,s.version(1));
        s.put(1,null);assertFalse(s.audio(0));assertFalse(s.audio(1));
    }
    @Test public void replacementRetryStopAndRestartRejectStaleCallbacks(){
        MultiviewSession s=new MultiviewSession();s.put(0,new MultiviewSession.Ref("source","a"));s.start();long first=s.version(0);assertTrue(s.accepts(0,first));
        s.put(0,new MultiviewSession.Ref("source","b"));assertFalse(s.accepts(0,first));long second=s.version(0);s.invalidate(0);assertFalse(s.accepts(0,second));
        long retry=s.version(0);s.stop();assertFalse(s.accepts(0,retry));assertFalse(s.audio(0));s.start();assertFalse(s.accepts(0,retry));assertTrue(s.accepts(0,s.version(0)));
    }
    @Test public void onlyTwoPanesAndIdentifiersAreAccepted(){
        MultiviewSession s=new MultiviewSession();assertThrows(IllegalArgumentException.class,()->s.select(2));assertThrows(IllegalArgumentException.class,()->s.ref(-1));assertThrows(IllegalArgumentException.class,()->new MultiviewSession.Ref("","key"));
    }
    @Test public void delayedValidationOfReplacedPaneDoesNotAffectOtherPane(){
        MultiviewSession s=new MultiviewSession();s.put(0,new MultiviewSession.Ref("source","a"));s.put(1,new MultiviewSession.Ref("source","b"));s.start();
        long oldA=s.version(0),b=s.version(1);s.put(0,new MultiviewSession.Ref("other","c"));
        assertFalse(s.accepts(0,oldA));assertTrue(s.accepts(1,b));s.select(1);s.select(1);assertTrue(s.audio(1));assertEquals(b,s.version(1));
        s.put(0,null);assertTrue(s.accepts(1,b));assertTrue(s.audio(1));s.stop();assertFalse(s.accepts(1,b));assertEquals("b",s.ref(1).key);assertEquals(1,s.selected());
    }
}
