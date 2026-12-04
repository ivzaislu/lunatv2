package app.lunatv.player.data;

import app.lunatv.player.model.*;
import java.util.Collections;
import okhttp3.HttpUrl;

/** Cabinet link parser. Contains credentials: never log or persist the original link as plain text. */
public final class VPortalLink {
    private final String endpoint,key;
    private VPortalLink(String endpoint,String key){this.endpoint=endpoint;this.key=key;}
    public static VPortalLink parse(String link)throws SourceException{
        if(link==null||link.length()>8192)throw invalid();
        String value=link.replace('\u00a0',' ').trim().replace("http\\://","http://").replace("https\\://","https://"),prefix="portal::[key:";
        if(!value.startsWith(prefix))throw invalid();
        int close=value.indexOf(']',prefix.length());
        if(close<0)throw invalid();
        String key=value.substring(prefix.length(),close),address=value.substring(close+1);
        if(key.isEmpty()||key.length()>1024||key.indexOf('[')>=0)throw invalid();
        for(int i=0;i<key.length();i++)if(Character.isWhitespace(key.charAt(i))||Character.isISOControl(key.charAt(i)))throw invalid();
        // Reject controls before HttpUrl can silently normalize them.
        for(int i=0;i<address.length();i++)if(Character.isWhitespace(address.charAt(i))||Character.isISOControl(address.charAt(i)))throw invalid();
        HttpUrl url=HttpUrl.parse(address);
        if(url==null||!url.username().isEmpty()||!url.password().isEmpty()||url.query()!=null||url.fragment()!=null)throw invalid();
        if(!url.encodedPath().endsWith("/"))url=url.newBuilder().addPathSegment("").build();
        return new VPortalLink(url.toString(),key);
    }
    private static SourceException invalid(){return new SourceException(SourceException.Kind.INVALID_SOURCE);}
    public SourceConfiguration configuration(String id,String name){
        return new SourceConfiguration(new IptvSource(id,IptvSource.Type.VPORTAL,name,endpoint,Collections.emptyMap()),"",key,"","AUTO","PAGED");
    }
    static void validate(SourceConfiguration config)throws SourceException{
        if(config==null||config.source.type!=IptvSource.Type.VPORTAL||!config.source.requestHeaders.isEmpty()||
            !config.username.isEmpty()||!config.registeredMac.isEmpty())throw invalid();
        VPortalLink parsed=parse("portal::[key:"+config.password+"]"+config.source.endpoint);
        if(!parsed.endpoint.equals(config.source.endpoint)||!parsed.key.equals(config.password))throw invalid();
    }
    @Override public String toString(){return "VPortalLink(redacted)";}
}
