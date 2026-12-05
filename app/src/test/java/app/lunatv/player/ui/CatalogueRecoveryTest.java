package app.lunatv.player.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class CatalogueRecoveryTest {
    @Test public void inFlightReadIsNotDuplicatedOnReturn(){
        CatalogueRecovery state=new CatalogueRecovery();
        long first=state.begin(false);
        assertTrue(first>0);assertEquals(0,state.begin(false));
        assertTrue(state.complete(first,true));assertFalse(state.failed());
    }
    @Test public void failedReadCanRetryAndOldCallbackIsIgnored(){
        CatalogueRecovery state=new CatalogueRecovery();
        long first=state.begin(false);
        assertTrue(state.complete(first,false));assertTrue(state.failed());
        long next=state.begin(false);
        assertTrue(next>first);assertFalse(state.failed());
        assertFalse(state.complete(first,true));assertTrue(state.complete(next,true));
    }
    @Test public void successfulEmptyCatalogueDoesNotTriggerRepeatedReads(){
        CatalogueRecovery state=new CatalogueRecovery();
        assertTrue(state.complete(state.begin(false),true));
        assertEquals(0,state.begin(true));assertFalse(state.failed());
    }
    @Test public void newerCatalogueOrDestroyedScreenInvalidatesOldRead(){
        CatalogueRecovery state=new CatalogueRecovery();
        long first=state.begin(false);state.invalidate();
        assertFalse(state.complete(first,false));assertFalse(state.failed());
        long next=state.begin(false);assertTrue(next>first);
        assertTrue(state.complete(next,true));
    }
}
