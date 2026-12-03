package app.lunatv.player.playback;
import org.junit.Test;
import static org.junit.Assert.*;
public class SourceSelectionTest {
    @Test public void acceptsOnlyCurrentAttempt(){
        assertTrue(SourceSelection.isCurrent("live-1","live-1"));
        assertFalse(SourceSelection.isCurrent("live-2","live-1"));
    }
    @Test public void inactiveOrMissingSourceRejectsDialog(){
        assertFalse(SourceSelection.isCurrent("",""));
        assertFalse(SourceSelection.isCurrent(null,"live-1"));
        assertFalse(SourceSelection.isCurrent("live-1",null));
    }
}
