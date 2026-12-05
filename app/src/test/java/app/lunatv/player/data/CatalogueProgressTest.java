package app.lunatv.player.data;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import static org.junit.Assert.*;

public class CatalogueProgressTest {
    @Test public void throttlesRepeatedStageButEmitsStageChanges(){
        AtomicLong clock=new AtomicLong();
        List<CatalogueProgress.Update> updates=new ArrayList<>();
        try(CatalogueProgress.Scope scope=CatalogueProgress.capture(updates::add,clock::get)){
            CatalogueProgress.publish(CatalogueProgress.Stage.LIVE,14,1000);
            CatalogueProgress.publish(CatalogueProgress.Stage.LIVE,28,1000);
            clock.set(500_000_000L);
            CatalogueProgress.publish(CatalogueProgress.Stage.LIVE,42,1000);
            CatalogueProgress.publish(CatalogueProgress.Stage.MOVIE,0,-1);
            CatalogueProgress.publish(CatalogueProgress.Stage.SAVING,42,-1);
        }
        CatalogueProgress.publish(CatalogueProgress.Stage.SERIES,1,1);
        assertEquals(4,updates.size());assertEquals(42,updates.get(1).received);assertEquals(1000,updates.get(1).total);
        assertEquals(CatalogueProgress.Stage.MOVIE,updates.get(2).stage);assertEquals(-1,updates.get(2).total);
        assertEquals(CatalogueProgress.Stage.SAVING,updates.get(3).stage);
    }
    @Test public void scopeDoesNotLeakAcrossThreadsOrAfterNestedCapture()throws Exception{
        List<CatalogueProgress.Update> outer=new ArrayList<>(),inner=new ArrayList<>();
        try(CatalogueProgress.Scope scope=CatalogueProgress.capture(outer::add,()->0L)){
            CatalogueProgress.publish(CatalogueProgress.Stage.LIVE,1,2);
            Thread other=new Thread(()->CatalogueProgress.publish(CatalogueProgress.Stage.MOVIE,99,100));other.start();other.join();
            try(CatalogueProgress.Scope nested=CatalogueProgress.capture(inner::add,()->0L)){
                CatalogueProgress.publish(CatalogueProgress.Stage.SERIES,2,3);
            }
            CatalogueProgress.publish(CatalogueProgress.Stage.SAVING,1,-1);
        }
        assertEquals(2,outer.size());assertEquals(1,inner.size());assertEquals(CatalogueProgress.Stage.SAVING,outer.get(1).stage);
    }
}
