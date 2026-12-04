package app.lunatv.player.playback;

import org.junit.Test;
import static org.junit.Assert.*;
import static app.lunatv.player.playback.RemotePressState.Owner.*;

public class RemotePressStateTest {
    private static final int KEY=23;
    @Test public void nativeOsdButtonRetainsRepeatAndRelease(){
        RemotePressState s=new RemotePressState();s.beginDown(KEY,0,OSD);
        assertFalse(s.suppressDown(KEY,1,OSD,true));assertFalse(s.release(KEY,OSD));
    }
    @Test public void settingsNavigationAllowsHeldMovement(){
        RemotePressState s=new RemotePressState();s.beginDown(KEY,0,SETTINGS);s.consume(KEY);
        assertFalse(s.suppressDown(KEY,1,SETTINGS,true));assertTrue(s.release(KEY,SETTINGS));
    }
    @Test public void guidePressCannotRepeatIntoFullscreenVideo(){
        RemotePressState s=new RemotePressState();s.beginDown(KEY,0,GUIDE);
        assertTrue(s.suppressDown(KEY,1,VIDEO,true));s.consume(KEY);assertTrue(s.release(KEY,VIDEO));
    }
    @Test public void releaseDoesNotActivateDifferentRegion(){
        RemotePressState s=new RemotePressState();s.beginDown(KEY,0,OSD);
        assertTrue(s.release(KEY,VIDEO));
    }
    @Test public void blockedPressDoesNotPoisonNextPhysicalPress(){
        RemotePressState s=new RemotePressState();s.beginDown(KEY,0,VIDEO);s.consume(KEY);s.blockRepeats(KEY);
        assertTrue(s.suppressDown(KEY,1,DRAWER,true));s.beginDown(KEY,0,DRAWER);
        assertFalse(s.suppressDown(KEY,1,DRAWER,true));assertFalse(s.release(KEY,DRAWER));
    }
    @Test public void focusLossRejectsOrphanVideoRepeatButNotUnmappedSystemKey(){
        RemotePressState s=new RemotePressState();s.beginDown(KEY,0,VIDEO);s.clear();
        assertTrue(s.suppressDown(KEY,1,VIDEO,true));assertFalse(s.suppressDown(KEY,1,GUIDE,false));
        assertFalse(s.suppressDown(24,1,null,false));
    }

    @Test public void guideZonesDoNotShareHeldKeys(){
        RemotePressState.Owner[] regions={GUIDE,GUIDE_GROUPS,GUIDE_HEADER,GUIDE_DETAILS};
        for(RemotePressState.Owner from:regions)for(RemotePressState.Owner to:regions){
            RemotePressState s=new RemotePressState();
            s.beginDown(KEY,0,from);
            assertEquals(from!=to,s.suppressDown(KEY,1,to,false));
            assertEquals(from!=to,s.release(KEY,to));
            s.beginDown(KEY,0,to);
            assertFalse(s.suppressDown(KEY,1,to,false));
            assertFalse(s.release(KEY,to));
        }
    }
    @Test public void detailsScrollingKeepsRepeatsWithinPanel(){
        RemotePressState s=new RemotePressState();
        s.beginDown(KEY,0,GUIDE_DETAILS);s.consume(KEY);
        assertFalse(s.suppressDown(KEY,1,GUIDE_DETAILS,false));
        assertTrue(s.release(KEY,GUIDE_DETAILS));
    }
}
