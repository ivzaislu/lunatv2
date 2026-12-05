package app.lunatv.player.ui;

import app.lunatv.player.model.EpgProgramme;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
public class GuideGridViewTest {
    private static final class FocusLog implements GuideGridView.Listener {
        final List<Integer> rows=new ArrayList<>();
        int detailsFocused,detailsOpened;
        public void request(long ticket,long from,long until,int first,int count){}
        public void focused(int row,EpgProgramme p,boolean loaded){rows.add(row);}
        public void activated(int row,EpgProgramme p,boolean live){fail("Catalogue update cannot activate playback");}
        public void groups(){}
        public void focusDetails(){detailsFocused++;}
        public void details(){detailsOpened++;}
    }
    @Test public void catalogueAndBoundsNotifyOnlyNewSelectedRow(){
        FocusLog log=new FocusLog();
        GuideGridView grid=new GuideGridView(RuntimeEnvironment.getApplication(),log);
        grid.setChannels(Arrays.asList("A","B","C"),2);
        log.rows.clear();
        grid.setCatalogue(System.currentTimeMillis()+30*86400000L,1,1,
            Arrays.asList("C","A","B"),Collections.emptyList(),0,true);
        assertEquals(Collections.singletonList(0),log.rows);
    }
    @Test public void emptyReplacementNeverReportsPreviousRow(){
        FocusLog log=new FocusLog();
        GuideGridView grid=new GuideGridView(RuntimeEnvironment.getApplication(),log);
        grid.setChannels(Arrays.asList("A","B"),1);
        log.rows.clear();
        grid.setCatalogue(System.currentTimeMillis()+30*86400000L,1,1,
            Collections.emptyList(),Collections.emptyList(),0,false);
        assertEquals(Collections.singletonList(-1),log.rows);
    }

    @Test public void pageDownFocusesDetailsWithoutActivatingPlaybackOrOpeningDialog(){
        FocusLog log=new FocusLog();
        GuideGridView grid=new GuideGridView(RuntimeEnvironment.getApplication(),log);
        grid.setChannels(Arrays.asList("A","B"),0);
        int key=android.view.KeyEvent.KEYCODE_PAGE_DOWN;
        assertTrue(grid.onKeyDown(key,new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,key)));
        assertEquals(1,log.detailsFocused);assertEquals(0,log.detailsOpened);
        assertTrue(grid.onKeyDown(key,new android.view.KeyEvent(1,2,android.view.KeyEvent.ACTION_DOWN,key,1)));
        assertEquals(1,log.detailsFocused);
        int info=android.view.KeyEvent.KEYCODE_INFO;
        assertTrue(grid.onKeyDown(info,new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,info)));
        assertEquals(1,log.detailsOpened);
    }
    private static final class ActivationScreen implements AutoCloseable,GuideGridView.Listener {
        final org.robolectric.android.controller.ActivityController<android.app.Activity> screen=org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup();
        final GuideGridView grid;long ticket,from,until;int first,count,activations;boolean live;EpgProgramme programme;
        ActivationScreen(long now){grid=new GuideGridView(screen.get(),this);screen.get().setContentView(grid);grid.measure(android.view.View.MeasureSpec.makeMeasureSpec(1280,1073741824),android.view.View.MeasureSpec.makeMeasureSpec(720,1073741824));grid.layout(0,0,1280,720);grid.setCatalogue(now,1,1,Collections.singletonList("No EPG channel"),Collections.emptyList(),0,false);assertEquals(1,count);assertTrue(grid.requestFocus());}
        public void request(long ticket,long from,long until,int first,int count){this.ticket=ticket;this.from=from;this.until=until;this.first=first;this.count=count;}
        public void focused(int row,EpgProgramme p,boolean loaded){}
        public void activated(int row,EpgProgramme p,boolean live){assertEquals(0,row);activations++;programme=p;this.live=live;}
        public void groups(){}
        void answer(List<EpgProgramme> rows){grid.accept(ticket,first,rows==null?null:Collections.singletonList(rows));}
        int contexts;
        public void channelContext(int row){assertEquals(0,row);contexts++;}
        void down(int repeat,long when){int key=android.view.KeyEvent.KEYCODE_DPAD_CENTER;screen.get().dispatchKeyEvent(new android.view.KeyEvent(10,when,android.view.KeyEvent.ACTION_DOWN,key,repeat));}
        void up(long when){int key=android.view.KeyEvent.KEYCODE_DPAD_CENTER;screen.get().dispatchKeyEvent(new android.view.KeyEvent(10,when,android.view.KeyEvent.ACTION_UP,key,0));}
        void ok(int repeat){down(repeat,11);if(repeat==0)up(12);}
        public void close(){screen.pause().stop().destroy();}
    }
    @Test public void emptyScheduleOutsideNowStillActivatesLiveChannel(){try(ActivationScreen s=new ActivationScreen(System.currentTimeMillis()+30*86400000L)){s.answer(Collections.emptyList());s.ok(0);assertEquals(1,s.activations);assertTrue(s.live);assertNull(s.programme);s.ok(3);assertEquals(1,s.activations);}}
    @Test public void loadingAndFailedSchedulesDoNotBlockChannelActivation(){for(boolean failed:new boolean[]{false,true})try(ActivationScreen s=new ActivationScreen(System.currentTimeMillis()-30*86400000L)){if(failed){s.answer(null);assertTrue(s.grid.loadFailed());}s.ok(0);assertEquals(1,s.activations);assertTrue(s.live);assertNull(s.programme);}}
    @Test public void knownPastCurrentAndFutureProgrammesKeepTheirActions(){for(int offset:new int[]{-30,0,30})try(ActivationScreen s=new ActivationScreen(System.currentTimeMillis()+offset*86400000L)){EpgProgramme programme=new EpgProgramme("channel",s.from,s.until,"Programme","","","");s.answer(Collections.singletonList(programme));s.ok(0);assertEquals(1,s.activations);assertSame(programme,s.programme);assertEquals(offset==0,s.live);}}
    @Test public void liveLongOkDoesNotTuneOnDownRepeatOrRelease(){try(ActivationScreen s=new ActivationScreen(System.currentTimeMillis())){
        s.answer(Collections.emptyList());s.down(0,11);assertEquals(0,s.activations);assertEquals(0,s.contexts);
        long held=10+android.view.ViewConfiguration.getLongPressTimeout();s.down(1,held);assertEquals(1,s.contexts);s.down(2,held+10);s.up(held+20);assertEquals(1,s.contexts);assertEquals(0,s.activations);
        s.ok(0);assertEquals(1,s.activations);
    }}
    @Test public void longOkWithoutRepeatAndCatalogueCancellation(){try(ActivationScreen s=new ActivationScreen(System.currentTimeMillis())){
        s.down(0,11);s.up(10+android.view.ViewConfiguration.getLongPressTimeout());assertEquals(1,s.contexts);assertEquals(0,s.activations);
        s.down(0,11);s.grid.setChannels(Collections.singletonList("Replacement"),0);s.up(12);assertEquals(0,s.activations);assertEquals(1,s.contexts);
    }}
    @Test public void emptyCatalogueCannotActivateOldChannel(){try(ActivationScreen s=new ActivationScreen(System.currentTimeMillis())){s.grid.setChannels(Collections.emptyList(),0);s.ok(0);assertEquals(0,s.activations);}}
}
