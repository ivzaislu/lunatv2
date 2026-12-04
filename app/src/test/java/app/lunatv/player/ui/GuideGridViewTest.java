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
}
