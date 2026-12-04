package app.lunatv.player.data;
import app.lunatv.player.model.Channel;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
public class CatchupPolicyTest {
    private static final long NOW=1700000000000L,START=NOW-7200000,END=NOW-3600000;
    private static Channel channel(String mode,String template,Map<String,String> attrs){return new Channel("Demo","https://example.test/live.ts?token=synthetic","","","","","",mode,template,1,Collections.singletonMap("Authorization","synthetic-header"),attrs);}
    private static Channel channel(String mode,String template){return channel(mode,template,Collections.emptyMap());}
    @Test public void programmeAvailabilityUsesFinishedWindowAndExactRetentionBoundary(){
        Channel c=channel("default","/archive/{utc}-{duration}.m3u8");
        assertEquals(CatchupPolicy.Availability.AVAILABLE,CatchupPolicy.availability(c,NOW-86400000L,NOW-82800000L,NOW));
        assertEquals(CatchupPolicy.Availability.EXPIRED,CatchupPolicy.availability(c,NOW-86400001L,NOW-82800000L,NOW));
        assertEquals(CatchupPolicy.Availability.FUTURE,CatchupPolicy.availability(c,NOW,NOW+3600000,NOW));
        assertEquals(CatchupPolicy.Availability.IN_PROGRESS,CatchupPolicy.availability(c,START,NOW+1,NOW));
        assertEquals(CatchupPolicy.Availability.INVALID_RANGE,CatchupPolicy.availability(c,END,START,NOW));
    }
    @Test public void replacesEpochAndDurationTokensWithoutLoggingUrl(){
        CatchupPolicy.Result result=CatchupPolicy.build(channel("default","/archive/{utc}-{duration}.m3u8?end=${end}&now=${now}"),START,END,NOW);
        assertEquals(CatchupPolicy.Availability.AVAILABLE,result.availability);assertEquals(3600000,result.durationMs);
        assertTrue(result.stream.url.contains("/archive/1699992800-3600.m3u8"));assertTrue(result.stream.url.contains("end=1699996400"));assertTrue(result.stream.url.contains("now=1700000000"));
        assertEquals("synthetic-header",result.stream.headers.get("Authorization"));assertFalse(result.toString().contains("example.test"));
    }
    @Test public void appendsQueryAndSupportsDividedUnits(){
        CatchupPolicy.Result result=CatchupPolicy.build(channel("append","&utc=${start}&minutes={duration:60}&ago={offset:60}"),START,END,NOW);
        assertEquals(CatchupPolicy.Availability.AVAILABLE,result.availability);
        assertTrue(result.stream.url.contains("token=synthetic&utc=1699992800&minutes=60&ago=120"));
    }
    @Test public void dateTokensAreUtcAcrossDst(){
        long start=java.time.Instant.parse("2024-03-31T00:30:00Z").toEpochMilli();
        CatchupPolicy.Result result=CatchupPolicy.build(channel("default","/archive/{Y}-{m}-{d}-{H}-{M}-{S}/{duration}"),start,start+3600000,start+7200000);
        assertTrue(result.stream.url.contains("/2024-03-31-00-30-00/3600"));
    }
    @Test public void correctionChangesRequestOnlyAndDoesNotMutateChannel(){
        Channel c=channel("default","/archive/{utc}/{duration}",Collections.singletonMap("catchup-correction","-0.5"));
        CatchupPolicy.Result result=CatchupPolicy.build(c,START,END,NOW);assertEquals(CatchupPolicy.Availability.AVAILABLE,result.availability);assertTrue(result.stream.url.contains("/1699991000/3600"));assertEquals("-0.5",c.attributes.get("catchup-correction"));
    }
    @Test public void shiftReplacesExistingTimestamps(){
        CatchupPolicy.Result result=CatchupPolicy.build(channel("shift",""),START,END,NOW);assertEquals(CatchupPolicy.Availability.AVAILABLE,result.availability);assertTrue(result.stream.url.contains("utc=1699992800"));assertTrue(result.stream.url.contains("lutc=1700000000"));
    }
    @Test public void unsupportedOrMalformedTemplatesNeverReturnLive(){
        String[] invalid={"/archive/{utc}/{catchup-id}","/archive/{utc}/{broken","/archive/{utc}/{duration:0}","/archive/static", "http://example.test/archive/{utc}","https://user:pass@example.test/{utc}"};
        for(String template:invalid){CatchupPolicy.Result result=CatchupPolicy.build(channel("default",template),START,END,NOW);assertEquals(template,CatchupPolicy.Availability.INVALID_TEMPLATE,result.availability);assertNull(result.stream);}
        assertEquals(CatchupPolicy.Availability.UNSUPPORTED_MODE,CatchupPolicy.build(channel("xtream",""),START,END,NOW).availability);
    }
    @Test public void crossOriginArchiveDoesNotReceiveLiveCredentials(){
        CatchupPolicy.Result result=CatchupPolicy.build(channel("default","https://archive.example.test/{utc}/{duration}"),START,END,NOW);assertEquals(CatchupPolicy.Availability.AVAILABLE,result.availability);assertTrue(result.stream.headers.isEmpty());
    }
}
