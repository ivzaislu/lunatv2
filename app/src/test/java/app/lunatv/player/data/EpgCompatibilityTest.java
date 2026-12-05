package app.lunatv.player.data;

import org.junit.Test;
import static org.junit.Assert.*;

public class EpgCompatibilityTest {
    @Test public void permitsSecureRedirectsButDoesNotFollowCredentialBearingCrossOriginOrDowngrade(){
        assertTrue(EpgCompatibility.redirectAllowed("http","a.test",80,true,true,"https","a.test",443,false));
        assertTrue(EpgCompatibility.redirectAllowed("https","a.test",443,false,false,"https","cdn.test",443,false));
        assertTrue(EpgCompatibility.redirectAllowed("http","a.test",80,true,true,"http","a.test",80,false));
        assertFalse(EpgCompatibility.redirectAllowed("https","a.test",443,true,true,"https","cdn.test",443,false));
        assertFalse(EpgCompatibility.redirectAllowed("https","a.test",443,false,true,"https","cdn.test",443,false));
        assertFalse(EpgCompatibility.redirectAllowed("https","a.test",443,false,false,"http","a.test",80,false));
        assertFalse(EpgCompatibility.redirectAllowed("http","a.test",80,false,false,"https","a.test",443,true));
        assertFalse(EpgCompatibility.redirectAllowed("http","a.test",80,false,false,"http","cdn.test",80,false));
    }
    @Test public void onlyInertXmltvDeclarationsAreAllowed(){
        for(String value:new String[]{" tv SYSTEM 'xmltv.dtd'"," tv SYSTEM \"https://example.invalid/xmltv.dtd\" ","tv","tv PUBLIC '-//XMLTV//DTD XMLTV//EN' 'xmltv.dtd'"})assertTrue(value,EpgCompatibility.harmlessDoctype(value));
        for(String value:new String[]{null,"","html","tv [<!ENTITY x 'value'>]","tv SYSTEM 'xmltv.dtd' [ ]","tv SYSTEM 'a' rubbish","tv SYSTEM 'a[bad]'","tv SYSTEM 'a<bad>'"})assertFalse(value,EpgCompatibility.harmlessDoctype(value));
    }
}
