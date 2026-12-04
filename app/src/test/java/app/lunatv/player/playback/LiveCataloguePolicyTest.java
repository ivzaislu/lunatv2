package app.lunatv.player.playback;

import org.junit.Test;
import static org.junit.Assert.*;
import static app.lunatv.player.playback.LiveCataloguePolicy.Change.*;
import static app.lunatv.player.playback.LiveCataloguePolicy.Focus.*;

public class LiveCataloguePolicyTest {
    @Test public void initialLoadNeverStartsAStream(){
        assertEquals(NONE,LiveCataloguePolicy.change(false,false,false,false));
        assertEquals(NONE,LiveCataloguePolicy.change(false,true,true,true));
    }
    @Test public void missingSelectionTakesPrecedenceOverRetune(){
        assertEquals(LOST,LiveCataloguePolicy.change(true,false,true,true));
    }
    @Test public void metadataOnlyChangesKeepPlayback(){
        assertEquals(KEEP,LiveCataloguePolicy.change(true,true,true,false));
    }
    @Test public void changedStreamAndExplicitRefreshRetune(){
        assertEquals(RETUNE,LiveCataloguePolicy.change(true,true,false,false));
        assertEquals(RETUNE,LiveCataloguePolicy.change(true,true,true,true));
    }
    @Test public void focusWaitsForVisibleActivityAndClosedSettings(){
        assertEquals(DEFER,LiveCataloguePolicy.afterLoss(false,false,true,true));
        assertEquals(DEFER,LiveCataloguePolicy.afterLoss(true,true,true,true));
    }
    @Test public void fallbackFocusDistinguishesEmptyGroupFromEmptyCatalogue(){
        assertEquals(CHANNELS,LiveCataloguePolicy.afterLoss(true,false,true,true));
        assertEquals(GROUPS,LiveCataloguePolicy.afterLoss(true,false,false,true));
        assertEquals(ADD_SOURCE,LiveCataloguePolicy.afterLoss(true,false,false,false));
    }
}
