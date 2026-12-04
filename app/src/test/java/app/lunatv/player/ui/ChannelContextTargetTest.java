package app.lunatv.player.ui;

import app.lunatv.player.model.*;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChannelContextTargetTest {
    private static StoredChannel row(long id,String source,String key,boolean hidden,String name){
        return new StoredChannel(id,source,key,new Channel(name,"https://example.invalid/live","group","",""),
            new ChannelPreferences(false,hidden,null,null,null),IptvSource.Type.M3U);
    }
    @Test public void sameKeyInAnotherSourceIsNeverSelected(){
        StoredChannel original=row(1,"a","1",false,"One"),other=row(2,"b","1",false,"One");
        ChannelContextTarget t=new ChannelContextTarget(original);
        assertTrue(t.matches(original));assertFalse(t.matches(other));
        assertNull(t.find(Collections.singletonList(other)));
    }
    @Test public void refreshAndReorderKeepOriginalIdentityNotRowIndex(){
        StoredChannel original=row(1,"a","1",false,"One"),other=row(2,"b","1",false,"One"),updated=row(99,"a","1",false,"New name");
        ChannelContextTarget t=new ChannelContextTarget(original);
        assertSame(updated,t.find(Arrays.asList(other,updated)));
        assertSame(updated,t.find(Arrays.asList(updated,other)));
    }
    @Test public void removedOrHiddenTargetCannotBeUsed(){
        ChannelContextTarget t=new ChannelContextTarget(row(1,"a","1",false,"One"));
        StoredChannel hidden=row(1,"a","1",true,"One");
        assertFalse(t.matches(hidden));assertFalse(t.matches(null));
        assertNull(t.find(Arrays.asList(row(2,"b","1",false,"One"),hidden)));
        assertNull(t.find(Collections.emptyList()));
    }
    @Test public void identityPartsCannotCollide(){
        ChannelContextTarget t=new ChannelContextTarget(row(1,"ab","c",false,"One"));
        assertFalse(t.matches(row(2,"a","bc",false,"One")));
    }
    @Test public void unavailableRowsCannotOpenContext(){
        for(StoredChannel invalid:Arrays.asList(null,row(1,"a","1",true,"One"))){
            try{new ChannelContextTarget(invalid);fail("Unavailable row accepted");}
            catch(IllegalArgumentException expected){}
        }
    }
}
