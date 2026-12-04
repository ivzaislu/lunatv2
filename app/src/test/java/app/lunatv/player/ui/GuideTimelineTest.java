package app.lunatv.player.ui;
import app.lunatv.player.model.EpgProgramme;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;
public class GuideTimelineTest {
    private EpgProgramme p(long start,long end,String title){return new EpgProgramme("one",start,end,title,"","","");}
    @Test public void gapsAndClippedEdgesCoverWholeWindow(){
        List<GuideTimeline.Cell> cells=GuideTimeline.cells(100,300,Arrays.asList(p(50,150,"A"),p(200,350,"B")));
        assertEquals(3,cells.size());assertEquals(100,cells.get(0).start);assertEquals(150,cells.get(0).end);
        assertNull(cells.get(1).programme);assertEquals(200,cells.get(1).end);assertEquals(300,cells.get(2).end);
    }
    @Test public void overlapsAreDeterministicAndNeverCoverTwice(){
        List<GuideTimeline.Cell> cells=GuideTimeline.cells(0,100,Arrays.asList(p(40,100,"B"),p(0,60,"A"),p(20,30,"Hidden")));
        assertEquals(2,cells.size());assertEquals("A",cells.get(0).programme.title);
        assertEquals(60,cells.get(1).start);assertEquals("B",cells.get(1).programme.title);
    }
    @Test public void selectionUsesHalfOpenBoundaries(){
        List<GuideTimeline.Cell> cells=GuideTimeline.cells(0,100,Collections.singletonList(p(20,60,"A")));
        assertEquals(0,GuideTimeline.cellAt(cells,19));assertEquals(1,GuideTimeline.cellAt(cells,20));
        assertEquals(2,GuideTimeline.cellAt(cells,60));
    }
    @Test public void noGuideStillHasSelectableGap(){
        List<GuideTimeline.Cell> cells=GuideTimeline.cells(0,100,Collections.emptyList());
        assertEquals(1,cells.size());assertNull(cells.get(0).programme);assertEquals(0,GuideTimeline.cellAt(cells,99));
    }
    @Test public void utcAlignmentUsesHalfHours(){
        assertEquals(0,GuideTimeline.aligned(1799999));assertEquals(1800000,GuideTimeline.aligned(1800000));
        assertEquals(-1800000,GuideTimeline.aligned(-1));
    }
}
