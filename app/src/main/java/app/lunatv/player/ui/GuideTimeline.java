package app.lunatv.player.ui;

import app.lunatv.player.model.EpgProgramme;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** UTC half-open intervals. Fill uncovered time, and deterministically clip overlapping records. */
final class GuideTimeline {
    static final long HALF_HOUR=1800000L,WINDOW=4*HALF_HOUR;
    static final class Cell {
        final long start,end;
        final EpgProgramme programme;
        Cell(long start,long end,EpgProgramme programme){this.start=start;this.end=end;this.programme=programme;}
    }
    static long aligned(long time){return Math.floorDiv(time,HALF_HOUR)*HALF_HOUR;}
    static final class Window {
        final long min,max,from,anchor;
        Window(long min,long max,long from,long anchor){this.min=min;this.max=max;this.from=from;this.anchor=anchor;}
    }
    static Window boundedWindow(long now,int past,int future,long from,long anchor){
        long min=aligned(now-past*86400000L);
        long max=Math.max(min,aligned(now+future*86400000L)-WINDOW);
        long start=Math.max(min,Math.min(max,from));
        return new Window(min,max,start,Math.max(start,Math.min(start+WINDOW-1,anchor)));
    }
    static List<Cell> cells(long from,long until,List<EpgProgramme> input){
        if(from>=until)throw new IllegalArgumentException("Invalid interval");
        List<EpgProgramme> sorted=new ArrayList<>(input);
        sorted.sort(Comparator.comparingLong((EpgProgramme p)->p.startMillis).thenComparingLong(p->p.endMillis).thenComparing(p->p.title));
        List<Cell> out=new ArrayList<>();long next=from;
        for(EpgProgramme p:sorted){
            long start=Math.max(next,p.startMillis),end=Math.min(until,p.endMillis);
            if(end<=start||start>=until)continue;
            if(start>next)out.add(new Cell(next,start,null));
            out.add(new Cell(start,end,p));next=end;
            if(next>=until)break;
        }
        if(next<until)out.add(new Cell(next,until,null));
        return Collections.unmodifiableList(out);
    }
    static int cellAt(List<Cell> cells,long time){
        for(int i=0;i<cells.size();i++)if(time>=cells.get(i).start&&time<cells.get(i).end)return i;
        return cells.isEmpty()?-1:time<cells.get(0).start?0:cells.size()-1;
    }
}
