package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.MediaEntry;
import app.lunatv.player.model.Playlist;
import app.lunatv.player.model.ProviderCategory;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONException;
import java.io.IOException;
import java.io.Reader;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** One instance per credential pair. Never log URLs: Xtream places secrets in query/path. */
public final class XtreamClient implements SourceClient {
    public enum Format { AUTO, TS, HLS }
    private static final long LIMIT=32L*1024*1024;
    private static final java.util.concurrent.ScheduledExecutorService CANCEL=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"xtream-cancel");t.setDaemon(true);return t;});
    private final OkHttpClient client;
    private final String username,password;
    private final Format preferred;
    private final long limit;
    public XtreamClient(String username,String password,Format preferred){
        this(new OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS)
            .readTimeout(45,TimeUnit.SECONDS).callTimeout(90,TimeUnit.SECONDS).build(),
            username,password,preferred,LIMIT);
    }
    XtreamClient(OkHttpClient client,String username,String password,Format preferred,long limit){
        if(!validCredential(username)||!validCredential(password)||preferred==null||limit<=0||limit>LIMIT)
            throw new IllegalArgumentException("Invalid Xtream configuration");
        this.client=client.newBuilder().followRedirects(false).followSslRedirects(false).build();
        this.username=username;this.password=password;this.preferred=preferred;this.limit=limit;
    }
    private static boolean validCredential(String value){
        return value!=null&&!value.isEmpty()&&!value.equals(".")&&!value.equals("..");
    }
    @Override public IptvSource.Type type(){return IptvSource.Type.XTREAM;}
    private HttpUrl base(IptvSource source)throws SourceException{
        if(source==null||source.type!=type())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        HttpUrl url=HttpUrl.parse(source.endpoint);
        if(url==null||!url.username().isEmpty()||!url.password().isEmpty()||url.query()!=null||url.fragment()!=null)
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        HttpUrl.Builder b=url.newBuilder();
        if(url.pathSegments().get(url.pathSize()-1).equals("player_api.php"))b.removePathSegment(url.pathSize()-1);
        HttpUrl result=b.build();
        if(result.pathSize()>1&&result.encodedPath().endsWith("/"))
            result=result.newBuilder().removePathSegment(result.pathSize()-1).build();
        return result;
    }
    private HttpUrl.Builder authenticated(HttpUrl base,String path){
        return base.newBuilder().addPathSegment(path).addQueryParameter("username",username).addQueryParameter("password",password);
    }
    private String request(IptvSource source,String action,String key,String value)throws SourceException{
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
        HttpUrl.Builder url=authenticated(base(source),"player_api.php");
        if(action!=null)url.addQueryParameter("action",action);
        if(key!=null)url.addQueryParameter(key,value);
        Request req;
        try{
            Request.Builder b=new Request.Builder().url(url.build()).header("User-Agent","LunaTV").header("Accept","application/json");
            for(Map.Entry<String,String> h:source.requestHeaders.entrySet()){
                switch(h.getKey().toLowerCase(Locale.ROOT)){
                    case "user-agent":case "referer":case "origin":case "authorization":case "cookie":
                        b.header(h.getKey(),h.getValue());break;
                    default:throw new IllegalArgumentException("Unsupported header");
                }
            }
            req=b.build();
        }catch(RuntimeException invalid){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
        okhttp3.Call call=client.newCall(req);Thread owner=Thread.currentThread();
        java.util.concurrent.ScheduledFuture<?> watcher=CANCEL.scheduleAtFixedRate(()->{if(owner.isInterrupted())call.cancel();},100,100,TimeUnit.MILLISECONDS);
        try(Response res=call.execute()){
            int code=res.code();
            // The credentials are in the URL itself. Never follow a provider API redirect automatically.
            if(code>=300&&code<400)throw new SourceException(SourceException.Kind.REDIRECT,code);
            if(code==401||code==403)throw new SourceException(SourceException.Kind.AUTHENTICATION,code);
            ResponseBody body=res.body();
            if(!res.isSuccessful()||body==null)throw new SourceException(SourceException.Kind.HTTP,code);
            Reader reader=new BoundedReader(body.charStream(),limit);
            StringBuilder result=new StringBuilder();char[] buffer=new char[8192];int count;
            while((count=reader.read(buffer))!=-1)result.append(buffer,0,count);
            return result.toString();
        }catch(SourceException ex){throw ex;}
        catch(IOException ex){throw new SourceException(Thread.currentThread().isInterrupted()?SourceException.Kind.CANCELLED:SourceException.Kind.NETWORK);}
        catch(RuntimeException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
        finally{watcher.cancel(false);}
    }
    public XtreamParser.Account account(IptvSource source)throws SourceException{
        try{
            XtreamParser.Account account=XtreamParser.account(request(source,null,null,null));
            if(!account.authenticated||(!account.status.isEmpty()&&!account.status.equalsIgnoreCase("Active")))
                throw new SourceException(SourceException.Kind.AUTHENTICATION);
            return account;
        }catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    static String extension(Format preferred,List<String> allowed)throws SourceException{
        boolean ts=false,hls=false;
        for(String format:allowed){
            ts|="ts".equalsIgnoreCase(format)||"mpegts".equalsIgnoreCase(format);
            hls|="m3u8".equalsIgnoreCase(format)||"hls".equalsIgnoreCase(format);
        }
        if(allowed.isEmpty())return preferred==Format.HLS?"m3u8":"ts";
        if(preferred==Format.TS&&ts)return "ts";
        if(preferred==Format.HLS&&hls)return "m3u8";
        if(preferred!=Format.AUTO)throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        if(ts)return "ts";if(hls)return "m3u8";
        throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
    }
    private List<ProviderCategory> categories(IptvSource source,String action)throws SourceException{
        try{return Collections.unmodifiableList(XtreamParser.categories(request(source,action,null,null)));}
        catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public List<ProviderCategory> liveCategories(IptvSource source)throws SourceException{return categories(source,"get_live_categories");}
    public List<ProviderCategory> movieCategories(IptvSource source)throws SourceException{return categories(source,"get_vod_categories");}
    public List<ProviderCategory> seriesCategories(IptvSource source)throws SourceException{return categories(source,"get_series_categories");}
    @Override public Playlist fetch(IptvSource source)throws SourceException{
        XtreamParser.Account account=account(source);
        String ext=extension(preferred,account.outputFormats);
        List<ProviderCategory> categories=liveCategories(source);
        try{
            List<Channel> channels=XtreamParser.live(request(source,"get_live_streams",null,null),
                base(source).toString(),username,password,ext,categories);
            if(channels.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
            Map<String,String> attrs=new LinkedHashMap<>();
            attrs.put("output",ext);attrs.put("server_timezone",account.serverTimezone);
            return new Playlist(channels,Collections.singletonList(xmltvUrl(source)),attrs);
        }catch(JSONException|IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public String archive(IptvSource source,Channel channel,long start,long end)throws SourceException{
        XtreamParser.Account account=account(source);
        return archiveUrl(base(source),username,password,channel.providerId,start,end,account.serverTimezone);
    }
    static String archiveUrl(HttpUrl base,String username,String password,String stream,long start,long end,String zone)throws SourceException{
        if(!validCredential(username)||!validCredential(password)||stream==null||!stream.matches("[0-9]+")||start<0||end<=start||start%60000!=0||!java.util.Arrays.asList(java.util.TimeZone.getAvailableIDs()).contains(zone))throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        java.text.SimpleDateFormat format=new java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm",Locale.ROOT);format.setTimeZone(java.util.TimeZone.getTimeZone(zone));
        String timestamp=format.format(new java.util.Date(start));
        if(timestamp.equals(format.format(new java.util.Date(start-3600000)))||timestamp.equals(format.format(new java.util.Date(start+3600000))))throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        long duration=end-start;long minutes=duration/60000+(duration%60000==0?0:1);
        return base.newBuilder().addPathSegment("timeshift").addPathSegment(username).addPathSegment(password).addPathSegment(Long.toString(minutes)).addPathSegment(timestamp).addPathSegment(stream+".ts").build().toString();
    }
    public String xmltvUrl(IptvSource source)throws SourceException{
        return authenticated(base(source),"xmltv.php").build().toString();
    }
    public List<MediaEntry> movies(IptvSource source)throws SourceException{
        try{return Collections.unmodifiableList(XtreamParser.movies(request(source,"get_vod_streams",null,null),
            base(source).toString(),username,password));}
        catch(JSONException|IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public List<MediaEntry> series(IptvSource source)throws SourceException{
        try{return Collections.unmodifiableList(XtreamParser.series(request(source,"get_series",null,null)));}
        catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public List<MediaEntry> episodes(IptvSource source,String seriesId)throws SourceException{
        if(seriesId==null||seriesId.trim().isEmpty())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        try{
            String json=request(source,"get_series_info","series_id",seriesId);
            Object episodes=new org.json.JSONObject(json).opt("episodes");
            if(!(episodes instanceof org.json.JSONArray)&&!(episodes instanceof org.json.JSONObject))
                throw new SourceException(SourceException.Kind.INVALID_RESPONSE);
            return Collections.unmodifiableList(XtreamParser.episodes(json,seriesId,base(source).toString(),username,password));
        }catch(JSONException|IllegalArgumentException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
}
