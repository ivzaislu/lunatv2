package app.lunatv.player.ui;

import app.lunatv.player.model.*;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.TimeZone;
import static org.junit.Assert.*;

public class DrawerGuideStateTest {
    private static final long NOW=1764936000000L;
    private StoredChannel row(String id){return new StoredChannel(1,"a",id,new Channel(id,"https://example.test/live","G",id,""),ChannelPreferences.DEFAULT,IptvSource.Type.M3U);}
    private EpgProgramme p(long start,long end,String name){return new EpgProgramme("x",start,end,name,"","","");}
    @Test public void staleChannelAndClosedPanelResponsesAreIgnored(){
        DrawerGuideState s=new DrawerGuideState(TimeZone.getTimeZone("UTC"));
        DrawerGuideState.Request a=s.focus(row("a"),NOW,2,2,false),b=s.focus(row("b"),NOW,2,2,false);
        assertFalse(s.accept(a.ticket,Collections.emptyList(),NOW));
        assertTrue(s.accept(b.ticket,Collections.singletonList(p(NOW-1,NOW+1,"B")),NOW));
        assertEquals("B",s.selected().title);
        DrawerGuideState.Request refresh=s.focus(row("b"),NOW,2,2,true);s.clear();
        assertFalse(s.accept(refresh.ticket,Collections.emptyList(),NOW));
    }
    @Test public void currentProgrammeAndRefreshPreserveExplicitSelection(){
        DrawerGuideState s=new DrawerGuideState(TimeZone.getTimeZone("UTC"));
        StoredChannel r=row("a");DrawerGuideState.Request req=s.focus(r,NOW,2,2,false);
        EpgProgramme before=p(NOW-200,NOW-100,"Earlier"),live=p(NOW-100,NOW+100,"Live"),next=p(NOW+100,NOW+200,"Next");
        assertTrue(s.accept(req.ticket,Arrays.asList(before,live,next),NOW));assertEquals(1,s.selectedIndex());
        s.select(next);assertNull(s.focus(r,NOW,2,2,false));
        DrawerGuideState.Request refresh=s.focus(r,NOW,2,2,true);
        assertTrue(s.accept(refresh.ticket,Arrays.asList(before,live,next),NOW));assertEquals(2,s.selectedIndex());
    }
    @Test public void dayPagesAreBoundedAndOldDayResultsRejected(){
        DrawerGuideState s=new DrawerGuideState(TimeZone.getTimeZone("UTC"));
        DrawerGuideState.Request first=s.focus(row("a"),NOW,1,1,false);
        DrawerGuideState.Request previous=s.step(-1,NOW);assertEquals(-1,s.day());assertNull(s.step(-1,NOW));
        assertFalse(s.accept(first.ticket,Collections.emptyList(),NOW));
        assertTrue(s.accept(previous.ticket,null,NOW));assertTrue(s.failed());assertTrue(s.next());
        assertNotNull(s.step(1,NOW));assertNotNull(s.step(1,NOW));assertNull(s.step(1,NOW));
    }
    @Test public void dayBoundsRespectDaylightSavingTransitions(){
        TimeZone zone=TimeZone.getTimeZone("Europe/Berlin");
        java.util.Calendar c=java.util.Calendar.getInstance(zone);c.clear();c.set(2026,java.util.Calendar.MARCH,29,12,0);
        long[] spring=DrawerGuideState.range(c.getTimeInMillis(),0,zone);assertEquals(23*3600000L,spring[1]-spring[0]);
        c.clear();c.set(2026,java.util.Calendar.OCTOBER,25,12,0);
        long[] autumn=DrawerGuideState.range(c.getTimeInMillis(),0,zone);assertEquals(25*3600000L,autumn[1]-autumn[0]);
    }
}
