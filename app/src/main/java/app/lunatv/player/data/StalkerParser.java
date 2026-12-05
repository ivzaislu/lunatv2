package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.MediaEntry;
import app.lunatv.player.model.ProviderCategory;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static app.lunatv.player.data.JsonFields.*;

public final class StalkerParser {
    private StalkerParser(){}
    public static final class Page<T> {
        public final List<T> items;
        public final int totalItems,pageSize,rawCount;
        public final boolean explicitPaging;
        Page(List<T> items,int totalItems,int pageSize,int rawCount){this(items,totalItems,pageSize,rawCount,false);}
        Page(List<T> items,int totalItems,int pageSize,int rawCount,boolean explicitPaging){
            this.items=Collections.unmodifiableList(new ArrayList<>(items));this.totalItems=totalItems;this.pageSize=pageSize;this.rawCount=rawCount;this.explicitPaging=explicitPaging;
        }
    }
    public static String token(String json) throws JSONException {
        Object js=payload(json);
        if(!(js instanceof JSONObject))throw new JSONException("Missing handshake response");
        String token=str((JSONObject)js,"token");if(token.isEmpty())throw new JSONException("Missing handshake token");
        return token;
    }
    public static List<ProviderCategory> categories(String json) throws JSONException {
        JSONArray array=rows(payload(json)); List<ProviderCategory> out=new ArrayList<>();
        for(int i=0;i<array.length();i++){
            JSONObject o=array.optJSONObject(i);String id=first(str(o,"id"),str(o,"category_id"));
            String name=first(str(o,"title"),str(o,"name"));
            if(!id.isEmpty()&&!name.isEmpty()&&!id.equals("*"))out.add(new ProviderCategory(id,name,str(o,"parent_id")));
        }
        return out;
    }
    public static Page<Channel> channels(String json,List<ProviderCategory> categories) throws JSONException {
        Object body=payload(json);JSONArray array=rows(body);
        Map<String,String> groups=new LinkedHashMap<>();for(ProviderCategory c:categories)groups.put(c.id,c.name);
        List<Channel> out=new ArrayList<>();
        for(int i=0;i<array.length();i++){
            JSONObject o=array.optJSONObject(i);String id=str(o,"id"),name=first(str(o,"name"),str(o,"title"));
            if(id.isEmpty()||name.isEmpty())continue;
            String cmd=str(o,"cmd"),groupId=first(str(o,"tv_genre_id"),str(o,"genre_id"),str(o,"category_id"));
            Map<String,String> attrs=new LinkedHashMap<>();attrs.put("category_id",groupId);attrs.put("stalker_cmd",cmd);
            int days=Math.max(0,integer(o,"tv_archive_duration",integer(o,"archive_duration",0)));
            String archive=days>0||flag(o,"tv_archive")?"stalker":"";
            // A cmd may be a temporary or internal portal reference; resolve it via create_link before playback.
            out.add(new Channel(name,"",first(groups.get(groupId),str(o,"genre")),first(str(o,"xmltv_id"),str(o,"epg_id"),id),
                first(str(o,"logo"),str(o,"screenshot_uri")),id,str(o,"number"),archive,"",days,Collections.emptyMap(),attrs));
        }
        return page(body,array,out);
    }
    public static Page<MediaEntry> media(String json,MediaEntry.Kind kind) throws JSONException {
        Object body=payload(json);JSONArray array=rows(body);List<MediaEntry> out=new ArrayList<>();
        for(int i=0;i<array.length();i++){
            JSONObject o=array.optJSONObject(i);String id=str(o,"id"),name=first(str(o,"name"),str(o,"title"));
            if(id.isEmpty()||name.isEmpty())continue;
            out.add(new MediaEntry(kind,id,name,first(str(o,"category_id"),str(o,"category")),
                first(str(o,"screenshot_uri"),str(o,"logo")),first(str(o,"description"),str(o,"plot")),
                "", "",str(o,"series_id"),integer(o,"season",0),integer(o,"episode",0),str(o,"cmd"),Collections.emptyMap(),VodAge.metadata(o)));
        }
        return page(body,array,out);
    }
    /** type=series variant: season rows contain a cmd and an array of episode numbers. */
    public static List<MediaEntry> seriesEpisodes(String json,String parent)throws JSONException{
        JSONArray data=rows(payload(json));List<MediaEntry> out=new ArrayList<>();
        for(int i=0;i<data.length();i++){
            JSONObject row=data.getJSONObject(i);String id=str(row,"id"),cmd=str(row,"cmd"),name=first(str(row,"name"),str(row,"title"));
            JSONArray episodes=row.getJSONArray("series");
            int season=integer(row,"season",integer(row,"season_number",-1));
            if(season<0){java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?i)(?:season|s)\\s*(\\d+)").matcher(name);if(m.find()){try{season=Integer.parseInt(m.group(1));}catch(NumberFormatException ex){throw new JSONException("Invalid season number");}}}
            if(id.isEmpty()||cmd.trim().isEmpty()||season<0||episodes.length()==0)throw new JSONException("Invalid season");
            for(int n=0;n<episodes.length();n++){
                int number=episodes.getInt(n);if(number<=0)throw new JSONException("Invalid episode");
                out.add(new MediaEntry(MediaEntry.Kind.EPISODE,id.length()+":"+id+":"+number,name+" · "+number,"",str(row,"screenshot_uri"),str(row,"description"),"","",parent,season,number,cmd,Collections.emptyMap(),VodAge.metadata(row)));
                if(out.size()>100000)throw new JSONException("Too many episodes");
            }
        }
        return out;
    }
    public static String resolvedLink(String json) throws JSONException {
        Object js=payload(json);
        String cmd=js instanceof JSONObject?first(str((JSONObject)js,"cmd"),str((JSONObject)js,"url")):
            js instanceof String?(String)js:"";
        cmd=cmd.trim();
        int space=cmd.indexOf(' ');
        if(space>0&&(cmd.startsWith("ffmpeg ")||cmd.startsWith("ffrt ")||cmd.startsWith("auto ")))cmd=cmd.substring(space+1).trim();
        String url=M3uParser.resolve(null,cmd);
        if(url.isEmpty())throw new JSONException("No HTTP playback URL in create_link response");
        return url;
    }
    private static Object payload(String json) throws JSONException {
        JSONObject root=new JSONObject(json);Object js=root.opt("js");
        if(js==null||js==JSONObject.NULL)throw new JSONException("Missing portal payload");
        return js;
    }
    private static JSONArray rows(Object js) throws JSONException {
        if(js instanceof JSONArray)return (JSONArray)js;
        if(js instanceof JSONObject){
            JSONArray a=((JSONObject)js).optJSONArray("data");
            if(a!=null)return a;
        }
        throw new JSONException("Missing portal rows");
    }
    private static <T> Page<T> page(Object body,JSONArray raw,List<T> items){
        JSONObject meta=body instanceof JSONObject?(JSONObject)body:null;
        int total=integer(meta,"total_items",raw.length()),size=integer(meta,"max_page_items",raw.length());
        boolean explicit=meta!=null&&meta.optInt("total_items",-1)==total&&meta.optInt("max_page_items",-1)==size&&size>0;
        return new Page<>(items,total,size,raw.length(),explicit);
    }
}
