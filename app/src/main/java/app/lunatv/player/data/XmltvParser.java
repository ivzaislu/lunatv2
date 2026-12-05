package app.lunatv.player.data;

import app.lunatv.player.model.EpgChannel;
import app.lunatv.player.model.EpgProgramme;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipEntry;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

public final class XmltvParser {
    public interface Sink {
        void channel(EpgChannel channel) throws IOException;
        void programme(EpgProgramme programme) throws IOException;
    }
    private static final Pattern DATE=Pattern.compile("^(\\d{12}(?:\\d{2})?)(?:\\s*([+-]\\d{4}|Z|UTC|GMT))?$",Pattern.CASE_INSENSITIVE);
    private XmltvParser(){}
    // Stream programmes to the caller rather than holding the entire guide in memory.
    // The caller owns the input stream. Use a transaction if replacing a persisted guide.
    public static void parse(InputStream input,Sink sink) throws IOException {
        parse(input,sink,512L*1024*1024);
    }
    static void parse(InputStream input,Sink sink,long limit)throws IOException{
        // Non-closing adapter: close decompression state, not the caller's stream.
        InputStream shield=new java.io.FilterInputStream(input){@Override public void close(){}};
        BufferedInputStream buffered=new BufferedInputStream(shield);
        buffered.mark(4);int a=buffered.read(),b=buffered.read();buffered.reset();
        if(a==0x1f&&b==0x8b){
            try(GZIPInputStream gzip=new GZIPInputStream(buffered)){
                parseDecoded(new LimitedInput(gzip,limit),sink);
            }
        }else if(a=='P'&&b=='K'){
            try(ZipInputStream zip=new ZipInputStream(buffered)){
                ZipEntry entry=zip.getNextEntry();
                if(entry==null||entry.isDirectory()||!entry.getName().toLowerCase(Locale.ROOT).endsWith(".xml"))
                    throw new IOException("Expected one XML entry in ZIP");
                parseDecoded(new LimitedInput(zip,limit),sink);
                zip.closeEntry();
                if(zip.getNextEntry()!=null)throw new IOException("Multiple ZIP entries are unsupported");
            }
        }else parseDecoded(new LimitedInput(buffered,limit),sink);
    }
    private static void parseDecoded(InputStream decoded,Sink sink)throws IOException{
        try{
            XmlPullParser p=XmlPullParserFactory.newInstance().newPullParser();
            // Some XmlPull implementations (including kXML2 on the JVM) reject
            // even setting an unsupported feature to false. It is false by default.
            if (p.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
                p.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
            }
            if (p.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
                throw new IOException("Cannot disable XML DTD processing");
            }
            p.setInput(decoded,null);
            // Reuse a formatter only within this parser invocation, not between worker threads.
            SimpleDateFormat dates=newDateFormat();
            boolean root=false,closed=false;
            for(int event=next(p);event!=XmlPullParser.END_DOCUMENT;event=next(p)){
                if(event==XmlPullParser.END_TAG&&p.getDepth()==1){closed=true;continue;}
                if(event!=XmlPullParser.START_TAG)continue;
                if(closed)throw new IOException("Multiple XML roots");
                if(!root){
                    if(!"tv".equals(p.getName()))throw new IOException("Not XMLTV");
                    root=true;continue;
                }
                if(p.getDepth()!=2)continue;
                if("channel".equals(p.getName()))readChannel(p,sink);
                else if("programme".equals(p.getName()))readProgramme(p,sink,dates);
                else skip(p);
            }
            if(!root||!closed)throw new IOException("Incomplete XMLTV");
            // Drain through the bound to verify compressed trailers/CRC before commit.
            byte[] tail=new byte[8192];while(decoded.read(tail)!=-1){}
        }catch(XmlPullParserException e){throw new IOException("Invalid XMLTV",e);}
    }
    private static void readChannel(XmlPullParser p,Sink sink)throws IOException,XmlPullParserException{
        String id=attr(p,"id"),icon="";List<String> names=new ArrayList<>();
        int depth=p.getDepth();
        for(int e=next(p);!(e==XmlPullParser.END_TAG&&p.getDepth()==depth);e=next(p)){
            if(e==XmlPullParser.END_DOCUMENT)throw new IOException("Truncated channel");
            if(e!=XmlPullParser.START_TAG)continue;
            if("display-name".equals(p.getName()))names.add(text(p));
            else if("icon".equals(p.getName())){if(icon.isEmpty())icon=attr(p,"src");skip(p);}
            else skip(p);
        }
        if(!id.isEmpty())sink.channel(new EpgChannel(id,icon,names));
    }
    private static void readProgramme(XmlPullParser p,Sink sink,SimpleDateFormat dates)throws IOException,XmlPullParserException{
        String channel=attr(p,"channel"),title="",desc="",category="",icon="";
        long start=dateMillis(attr(p,"start"),dates),end=dateMillis(attr(p,"stop"),dates);
        int depth=p.getDepth();
        for(int e=next(p);!(e==XmlPullParser.END_TAG&&p.getDepth()==depth);e=next(p)){
            if(e==XmlPullParser.END_DOCUMENT)throw new IOException("Truncated programme");
            if(e!=XmlPullParser.START_TAG)continue;
            switch(p.getName()){
                case "title":{String v=text(p);if(title.isEmpty())title=v;break;}
                case "desc":{String v=text(p);if(desc.isEmpty())desc=v;break;}
                case "category":{String v=text(p);if(category.isEmpty())category=v;break;}
                case "icon":if(icon.isEmpty())icon=attr(p,"src");skip(p);break;
                default:skip(p);
            }
        }
        if(!channel.isEmpty()&&start!=Long.MIN_VALUE&&end>start&&!title.isEmpty())
            sink.programme(new EpgProgramme(channel,start,end,title,desc,category,icon));
    }
    private static int next(XmlPullParser p)throws IOException,XmlPullParserException{
        int e=p.nextToken();
        // XMLTV commonly declares xmltv.dtd. Accept only the inert declaration;
        // PROCESS_DOCDECL remains disabled and internal subsets are prohibited.
        if(e==XmlPullParser.DOCDECL&&(p.getDepth()!=0||!EpgCompatibility.harmlessDoctype(p.getText())))
            throw new IOException("XMLTV DTDs are not allowed");
        return e;
    }
    private static void skip(XmlPullParser p)throws IOException,XmlPullParserException{
        int depth=p.getDepth();
        for(int e=next(p);!(e==XmlPullParser.END_TAG&&p.getDepth()==depth);e=next(p))
            if(e==XmlPullParser.END_DOCUMENT)throw new IOException("Truncated XMLTV");
    }
    private static String text(XmlPullParser p)throws IOException,XmlPullParserException{
        int depth=p.getDepth();StringBuilder b=new StringBuilder();
        for(int e=next(p);!(e==XmlPullParser.END_TAG&&p.getDepth()==depth);e=next(p)){
            if(e==XmlPullParser.END_DOCUMENT)throw new IOException("Truncated XMLTV");
            if(e==XmlPullParser.TEXT||e==XmlPullParser.CDSECT||e==XmlPullParser.ENTITY_REF){
                if(p.getText()!=null)b.append(p.getText());
            }
        }
        return b.toString().trim();
    }
    private static String attr(XmlPullParser p,String key){String v=p.getAttributeValue(null,key);return v==null?"":v;}
    static long dateMillis(String value){return dateMillis(value,newDateFormat());}
    private static SimpleDateFormat newDateFormat(){
        SimpleDateFormat f=new SimpleDateFormat("yyyyMMddHHmmss Z",Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));f.setLenient(false);return f;
    }
    private static long dateMillis(String value,SimpleDateFormat f){
        Matcher m=DATE.matcher(value.trim());if(!m.matches())return Long.MIN_VALUE;
        String digits=m.group(1),zone=m.group(2);
        if(digits.length()==12)digits+="00";
        if(zone==null||zone.equalsIgnoreCase("Z")||zone.equalsIgnoreCase("UTC")||zone.equalsIgnoreCase("GMT"))zone="+0000";
        try{return f.parse(digits+" "+zone).getTime();}catch(ParseException e){return Long.MIN_VALUE;}
    }
}
