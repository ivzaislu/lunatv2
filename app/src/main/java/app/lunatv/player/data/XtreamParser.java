package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.MediaEntry;
import app.lunatv.player.model.ProviderCategory;
import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static app.lunatv.player.data.JsonFields.*;

public final class XtreamParser {
    private XtreamParser(){}
    public static final class Account {
        public final boolean authenticated;
        public final String status, expiry, serverTimezone;
        public final int maxConnections, activeConnections;
        public final List<String> outputFormats;
        Account(JSONObject u,JSONObject server) {
            authenticated=flag(u,"auth");status=str(u,"status");expiry=str(u,"exp_date");
            serverTimezone=str(server,"timezone");
            maxConnections=integer(u,"max_connections",0);activeConnections=integer(u,"active_cons",0);
            List<String> formats=new ArrayList<>();
            JSONArray a=u.optJSONArray("allowed_output_formats");
            if(a!=null)for(int i=0;i<a.length();i++)if(a.opt(i) instanceof String)formats.add(a.optString(i));
            outputFormats=Collections.unmodifiableList(formats);
        }
    }
    public static Account account(String json) throws JSONException {
        JSONObject root=new JSONObject(json);
        JSONObject user=root.optJSONObject("user_info");
        if(user==null)throw new JSONException("Missing user_info");
        return new Account(user,root.optJSONObject("server_info"));
    }
    public static List<ProviderCategory> categories(String json) throws JSONException {
        JSONArray array=new JSONArray(json);
        List<ProviderCategory> out=new ArrayList<>();
        for(int i=0;i<array.length();i++){
            JSONObject o=array.optJSONObject(i);String id=str(o,"category_id"),name=str(o,"category_name");
            if(!id.isEmpty()&&!name.isEmpty())out.add(new ProviderCategory(id,name,str(o,"parent_id")));
        }
        return out;
    }
    public static List<Channel> live(String json,String server,String username,String password,
                                     String extension,List<ProviderCategory> categories) throws JSONException {
        Map<String,String> groups=new LinkedHashMap<>();
        for(ProviderCategory c:categories)groups.put(c.id,c.name);
        JSONArray array=new JSONArray(json); List<Channel> out=new ArrayList<>();
        for(int i=0;i<array.length();i++){
            JSONObject o=array.optJSONObject(i);String id=str(o,"stream_id"),name=str(o,"name");
            if(id.isEmpty()||name.isEmpty())continue;
            String category=str(o,"category_id"),group=groups.get(category);
            Map<String,String> attrs=new LinkedHashMap<>();attrs.put("category_id",category);
            int days=flag(o,"tv_archive")?Math.max(0,integer(o,"tv_archive_duration",0)):0;
            String direct=M3uParser.resolve(null,str(o,"direct_source"));
            String url=direct.isEmpty()?streamUrl(server,"live",username,password,id,first(extension,"ts")):direct;
            out.add(new Channel(name,url,group==null?"":group,str(o,"epg_channel_id"),str(o,"stream_icon"),
                id,str(o,"num"),days>0?"xtream":"","",days,Collections.emptyMap(),attrs));
        }
        return out;
    }
    public static List<MediaEntry> movies(String json,String server,String username,String password) throws JSONException {
        JSONArray array=new JSONArray(json); List<MediaEntry> out=new ArrayList<>();
        for(int i=0;i<array.length();i++){
            JSONObject o=array.optJSONObject(i);String id=str(o,"stream_id"),name=str(o,"name");
            if(id.isEmpty()||name.isEmpty())continue;
            String ext=first(str(o,"container_extension"),"mp4");
            String url=M3uParser.resolve(null,str(o,"direct_source"));
            if(url.isEmpty())url=streamUrl(server,"movie",username,password,id,ext);
            out.add(new MediaEntry(MediaEntry.Kind.MOVIE,id,name,str(o,"category_id"),str(o,"stream_icon"),str(o,"plot"),ext,url,"",0,0,"",java.util.Collections.emptyMap(),VodAge.metadata(o)));
        }
        return out;
    }
    public static List<MediaEntry> series(String json) throws JSONException {
        JSONArray array=new JSONArray(json);List<MediaEntry> out=new ArrayList<>();
        for(int i=0;i<array.length();i++){
            JSONObject o=array.optJSONObject(i);String id=str(o,"series_id"),name=str(o,"name");
            if(!id.isEmpty()&&!name.isEmpty())out.add(new MediaEntry(MediaEntry.Kind.SERIES,id,name,str(o,"category_id"),
                first(str(o,"cover"),str(o,"stream_icon")),str(o,"plot"),"","","",0,0,"",java.util.Collections.emptyMap(),VodAge.metadata(o)));
        }
        return out;
    }
    public static List<MediaEntry> episodes(String json,String seriesId,String server,String username,String password) throws JSONException {
        JSONObject root=new JSONObject(json);Object value=root.opt("episodes");
        List<MediaEntry> out=new ArrayList<>();
        if(value instanceof JSONObject){
            JSONObject seasons=(JSONObject)value;
            Iterator<String> keys=seasons.keys();
            while(keys.hasNext()){String k=keys.next();addEpisodes(out,seasons.optJSONArray(k),numeric(k),seriesId,server,username,password);}
        }else if(value instanceof JSONArray){
            JSONArray seasons=(JSONArray)value;
            for(int i=0;i<seasons.length();i++){
                if(seasons.opt(i) instanceof JSONArray)addEpisodes(out,seasons.optJSONArray(i),i+1,seriesId,server,username,password);
                else if(seasons.opt(i) instanceof JSONObject)addEpisode(out,seasons.optJSONObject(i),0,seriesId,server,username,password);
            }
        }
        Collections.sort(out,(a,b)->{int s=Integer.compare(a.season,b.season);return s!=0?s:Integer.compare(a.episode,b.episode);});
        return out;
    }
    private static void addEpisodes(List<MediaEntry> out,JSONArray array,int season,String seriesId,String server,String user,String pass){
        if(array==null)return;for(int i=0;i<array.length();i++)addEpisode(out,array.optJSONObject(i),season,seriesId,server,user,pass);
    }
    private static void addEpisode(List<MediaEntry> out,JSONObject o,int season,String seriesId,String server,String user,String pass){
        String id=str(o,"id");if(id.isEmpty())return;
        JSONObject info=o.optJSONObject("info");
        String ext=first(str(o,"container_extension"),"mp4");
        String url=M3uParser.resolve(null,str(o,"direct_source"));
        if(url.isEmpty())url=streamUrl(server,"series",user,pass,id,ext);
        out.add(new MediaEntry(MediaEntry.Kind.EPISODE,id,first(str(o,"title"),str(o,"name")),"",
            str(info,"movie_image"),str(info,"plot"),ext,url,seriesId,integer(o,"season",season),integer(o,"episode_num",0),"",java.util.Collections.emptyMap(),VodAge.inherit(VodAge.fields(o),VodAge.fields(info))));
    }
    static String streamUrl(String server,String type,String user,String pass,String id,String ext){
        HttpUrl base=HttpUrl.get(server);
        if(!ext.matches("[A-Za-z0-9]+"))throw new IllegalArgumentException("Invalid extension");
        if(base.pathSize()>1&&base.encodedPath().endsWith("/"))
            base=base.newBuilder().removePathSegment(base.pathSize()-1).build();
        return base.newBuilder().query(null).fragment(null).addPathSegment(type).addPathSegment(user).addPathSegment(pass)
            .addPathSegment(id+"."+ext).build().toString();
    }
    private static int numeric(String s){try{return Integer.parseInt(s);}catch(NumberFormatException e){return 0;}}
}
