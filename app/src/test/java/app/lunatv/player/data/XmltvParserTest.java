package app.lunatv.player.data;
import org.junit.Test;
import app.lunatv.player.model.EpgChannel;
import app.lunatv.player.model.EpgProgramme;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import static org.junit.Assert.*;

public class XmltvParserTest {
    private static final String XML="<tv><channel id=\"one\"><display-name>One &amp; Two</display-name><icon src=\"https://example.com/logo.png\"/></channel>"
        +"<programme channel=\"one\" start=\"20261203200000 +0100\" stop=\"20261203210000 +0100\"><title>Film</title><desc><![CDATA[Some info]]></desc><category>Drama</category></programme>"
        +"<programme channel=\"one\" start=\"invalid\" stop=\"invalid\"><title>Bad</title></programme></tv>";
    private static class Collect implements XmltvParser.Sink {
        final List<EpgChannel> channels=new ArrayList<>();
        final List<EpgProgramme> programmes=new ArrayList<>();
        public void channel(EpgChannel c){channels.add(c);}
        public void programme(EpgProgramme p){programmes.add(p);}
    }
    @Test public void streamingXmlAndOffsets() throws Exception {
        Collect c=new Collect();
        XmltvParser.parse(new ByteArrayInputStream(XML.getBytes(StandardCharsets.UTF_8)),c);
        assertEquals("One & Two",c.channels.get(0).displayNames.get(0));
        assertEquals(1,c.programmes.size());EpgProgramme p=c.programmes.get(0);
        assertEquals("Some info",p.description);
        assertEquals(XmltvParser.dateMillis("20261203190000 +0000"),p.startMillis);
        assertEquals(3600000L,p.endMillis-p.startMillis);
        assertEquals(Long.MIN_VALUE,XmltvParser.dateMillis("20260230200000 +0100"));
    }
    @Test public void gzippedGuide() throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(GZIPOutputStream gz=new GZIPOutputStream(bytes)){gz.write(XML.getBytes(StandardCharsets.UTF_8));}
        Collect c=new Collect();
        XmltvParser.parse(new ByteArrayInputStream(bytes.toByteArray()),c);
        assertEquals(1,c.programmes.size());
    }
    @Test public void rejectsDoctype() {
        String xml="<!DOCTYPE tv [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><tv><channel id=\"x\"><display-name>&x;</display-name></channel></tv>";
        assertThrows(IOException.class,()->XmltvParser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),new Collect()));
    }

    @Test public void acceptsInertXmltvDoctypeWithoutLoadingExternalDtd()throws Exception{
        for(String declaration:new String[]{"<!DOCTYPE tv SYSTEM \"https://example.invalid/xmltv.dtd\">","<!DOCTYPE tv SYSTEM 'xmltv.dtd'>","<!DOCTYPE tv>"}){
            Collect c=new Collect();
            XmltvParser.parse(new ByteArrayInputStream((declaration+XML).getBytes(StandardCharsets.UTF_8)),c);
            assertEquals(1,c.programmes.size());
        }
    }
    @Test public void rejectsInternalSubsetEvenWithoutEntityUse(){
        String xml="<!DOCTYPE tv [<!ENTITY x 'synthetic'>]>"+XML;
        assertThrows(IOException.class,()->XmltvParser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),new Collect()));
    }

    @Test public void reusedDateFormatterPreservesMixedOffsetsAndStrictValidation()throws Exception{
        String xml="<tv><programme channel='one' start='20261203200000 +0100' stop='20261203210000 +0100'><title>East</title></programme>"
            +"<programme channel='one' start='20260230200000 +0100' stop='20260230210000 +0100'><title>Invalid</title></programme>"
            +"<programme channel='one' start='20261203140000 -0500' stop='20261203150000 -0500'><title>West</title></programme>"
            +"<programme channel='one' start='20261203190000' stop='20261203200000 UTC'><title>UTC</title></programme></tv>";
        Collect c=new Collect();XmltvParser.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),c);
        assertEquals(3,c.programmes.size());long expected=XmltvParser.dateMillis("20261203190000 +0000");
        for(EpgProgramme p:c.programmes){assertEquals(expected,p.startMillis);assertEquals(3600000L,p.endMillis-p.startMillis);}
    }
}
