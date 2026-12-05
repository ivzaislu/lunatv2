package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.SourceConfiguration;
import org.json.JSONObject;
import org.json.JSONArray;
import org.json.JSONException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Iterator;

final class ProtectedRecords {
    private final SecretCipher cipher;
    ProtectedRecords(SecretCipher cipher){this.cipher=cipher;}
    byte[] configuration(SourceConfiguration config){
        try{
            JSONObject o=new JSONObject();
            o.put("endpoint",config.source.endpoint);o.put("headers",new JSONObject(config.source.requestHeaders));
            o.put("username",config.username);o.put("password",config.password);o.put("mac",config.registeredMac);
            o.put("format",config.outputFormat);o.put("mode",config.catalogueMode);
            return cipher.seal(SecretCipher.scope("config",config.source.id,""),o.toString());
        }catch(JSONException ex){throw new SecretStorageException();}
    }
    SourceConfiguration configuration(String id,IptvSource.Type type,String name,byte[] blob){
        try{
            JSONObject o=new JSONObject(cipher.open(SecretCipher.scope("config",id,""),blob));
            IptvSource source=new IptvSource(id,type,name,o.getString("endpoint"),map(o.getJSONObject("headers")));
            return new SourceConfiguration(source,o.getString("username"),o.getString("password"),o.getString("mac"),
                o.getString("format"),o.getString("mode"));
        }catch(JSONException ex){throw new SecretStorageException();}
    }
    byte[] channel(String id,String key,Channel c){
        try{
            JSONObject o=new JSONObject();
            o.put("url",c.url==null?"":c.url);o.put("logo",c.logo==null?"":c.logo);
            o.put("catchup_source",c.catchupSource==null?"":c.catchupSource);
            o.put("headers",new JSONObject(c.headers));o.put("attributes",new JSONObject(c.attributes));
            return cipher.seal(SecretCipher.scope("channel",id,key),o.toString());
        }catch(JSONException ex){throw new SecretStorageException();}
    }
    Channel channel(String id,String key,Channel visible,byte[] blob){
        try(SecretCipher.Reader reader=cipher.reader()){
            return channel(id,key,visible.name,visible.group,visible.tvgId,visible.providerId,visible.number,visible.catchup,visible.catchupDays,blob,reader);
        }
    }
    Channel channel(String id,String key,String name,String group,String tvgId,String providerId,String number,String catchup,int days,byte[] blob,SecretCipher.Reader reader){
        try{
            JSONObject o=new JSONObject(reader.open(SecretCipher.scope("channel",id,key),blob));
            return new Channel(name,o.getString("url"),group,tvgId,o.getString("logo"),providerId,number,catchup,o.getString("catchup_source"),days,
                map(o.getJSONObject("headers")),map(o.getJSONObject("attributes")));
        }catch(JSONException ex){throw new SecretStorageException();}
    }
    byte[] epg(String id,List<String> urls){
        return cipher.seal(SecretCipher.scope("epg",id,""),new JSONArray(urls).toString());
    }
    List<String> epg(String id,byte[] blob){
        if(blob==null)return Collections.emptyList();
        try{
            JSONArray a=new JSONArray(cipher.open(SecretCipher.scope("epg",id,""),blob));
            List<String> out=new ArrayList<>();for(int i=0;i<a.length();i++)out.add(a.getString(i));
            return Collections.unmodifiableList(out);
        }catch(JSONException ex){throw new SecretStorageException();}
    }
    private static Map<String,String> map(JSONObject o)throws JSONException{
        Map<String,String> result=new LinkedHashMap<>();
        Iterator<String> keys=o.keys();while(keys.hasNext()){String k=keys.next();result.put(k,o.getString(k));}
        return result;
    }
}
