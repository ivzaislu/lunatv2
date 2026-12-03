package app.lunatv.player.playback;
import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;
public class RefreshRatePolicyTest {
    private static RefreshRatePolicy.Mode mode(int id,float hz){return new RefreshRatePolicy.Mode(id,1920,1080,hz);}
    private static final RefreshRatePolicy.Mode SIXTY=mode(1,60), FIFTY=mode(2,50), FIFTY_NINE=mode(3,59.94f),
        TWENTY_FOUR=mode(4,24), FRACTIONAL=mode(5,23.976f), FORTY_EIGHT=mode(6,48);
    private static final List<RefreshRatePolicy.Mode> MODES=Arrays.asList(SIXTY,FIFTY,FIFTY_NINE,TWENTY_FOUR,FRACTIONAL,FORTY_EIGHT);
    @Test public void keepsMatchingCurrentMode(){
        assertEquals(2,RefreshRatePolicy.choose(25,FIFTY,MODES).id);
        assertEquals(1,RefreshRatePolicy.choose(30,SIXTY,MODES).id);
    }
    @Test public void palRatesUseFiftyHertz(){
        assertEquals(2,RefreshRatePolicy.choose(25,SIXTY,MODES).id);
        assertEquals(2,RefreshRatePolicy.choose(50,SIXTY,MODES).id);
    }
    @Test public void fractionalRatesAreNotRoundedToInteger(){
        assertEquals(3,RefreshRatePolicy.choose(29.97f,SIXTY,MODES).id);
        assertEquals(5,RefreshRatePolicy.choose(23.976f,SIXTY,MODES).id);
        assertEquals(6,RefreshRatePolicy.choose(24,SIXTY,MODES).id);
    }
    @Test public void noIncompatibleOrDifferentResolutionMode(){
        assertNull(RefreshRatePolicy.choose(25,SIXTY,Arrays.asList(SIXTY,new RefreshRatePolicy.Mode(9,3840,2160,50))));
        assertNull(RefreshRatePolicy.choose(-1,SIXTY,MODES));
        assertNull(RefreshRatePolicy.choose(Float.NaN,SIXTY,MODES));
    }
}
