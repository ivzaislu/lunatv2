package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Source-scoped identity. Prefer unique provider IDs, then unique EPG IDs, then URL.
 * Ambiguous IDs are separated by URL/command and metadata; exact duplicate identities collapse.
 * URLs without a stable ID may lose identity when the provider changes the URL.
 */
public final class ChannelIdentity {
    private ChannelIdentity(){}
    public static String digest(String value){
        try{
            byte[] data=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            char[] hex="0123456789abcdef".toCharArray(),out=new char[data.length*2];
            for(int i=0;i<data.length;i++){out[i*2]=hex[(data[i]&255)>>>4];out[i*2+1]=hex[data[i]&15];}
            return new String(out);
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static String value(String v){return v==null?"":v.trim();}
    private static String field(String v){String s=value(v);return s.length()+":"+s;}
    private static String primary(Channel c){
        if(!value(c.providerId).isEmpty())return "provider:"+field(c.providerId);
        if(!value(c.tvgId).isEmpty())return "epg:"+field(c.tvgId);
        return "stream:"+field(c.url)+field(c.attributes.get("stalker_cmd"));
    }
    private static String variant(Channel c){
        return field(c.url)+field(c.attributes.get("stalker_cmd"))+field(c.name)+field(c.group)+field(c.number);
    }
    public static Map<String,Channel> assign(List<Channel> channels){
        // Count distinct variants, not repeated identical records.
        Map<String,Map<String,Channel>> grouped=new HashMap<>();
        for(Channel c:channels)grouped.computeIfAbsent(primary(c),k->new LinkedHashMap<>()).putIfAbsent(variant(c),c);
        Map<String,Channel> out=new LinkedHashMap<>();
        for(Channel c:channels){
            String base=primary(c);
            if(grouped.get(base).size()>1)base+=":variant:"+variant(c);
            out.putIfAbsent(digest(base),c);
        }
        return out;
    }
}
