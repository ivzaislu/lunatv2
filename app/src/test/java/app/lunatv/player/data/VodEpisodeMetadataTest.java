package app.lunatv.player.data;
import org.junit.Test;
import static org.junit.Assert.*;
public class VodEpisodeMetadataTest {
    @Test public void explicitAndInheritedNumbers(){
        assertEquals(3,VodEpisodeMetadata.season(3,"Season 9",1));
        assertEquals(2,VodEpisodeMetadata.season(-1,"Сезон 02",0));
        assertEquals(4,VodEpisodeMetadata.season(-1,"Staffel 4",0));
        assertEquals(5,VodEpisodeMetadata.season(-1,"S05E03",0));
        assertEquals(3,VodEpisodeMetadata.episode(-1,"S05E03",1));
        assertEquals(7,VodEpisodeMetadata.episode(7,"Episode 1",2));
        assertEquals(1,VodEpisodeMetadata.season(-1,"News 24",1));
        assertEquals(6,VodEpisodeMetadata.episode(-1,"unknown",6));
    }
}
