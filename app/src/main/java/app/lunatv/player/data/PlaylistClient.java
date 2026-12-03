package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class PlaylistClient implements SourceClient {
    private static final long DEFAULT_LIMIT=32L*1024*1024;
    private static final int MAX_REDIRECTS=5;
    private final OkHttpClient client;
    private final long characterLimit;
    public PlaylistClient(){
        this(new OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS)
            .readTimeout(45,TimeUnit.SECONDS).callTimeout(90,TimeUnit.SECONDS).build(),DEFAULT_LIMIT);
    }
    public PlaylistClient(OkHttpClient client){this(client,DEFAULT_LIMIT);}
    PlaylistClient(OkHttpClient client,long limit){
        if(limit<=0||limit>DEFAULT_LIMIT)throw new IllegalArgumentException("Invalid playlist limit");
        this.client=client.newBuilder().followRedirects(false).followSslRedirects(false).build();
        characterLimit=limit;
    }
    @Override public IptvSource.Type type(){return IptvSource.Type.M3U;}
    public List<Channel> load(String url)throws IOException{return loadPlaylist(url).channels;}
    public Playlist loadPlaylist(String url)throws IOException{
        if(url==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        return fetch(IptvSource.m3u(url));
    }
    @Override public Playlist fetch(IptvSource source)throws SourceException{
        if(source==null||source.type!=type())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        HttpUrl url=HttpUrl.parse(source.endpoint);
        if(url==null)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        boolean sendCustom=true;
        for(int hops=0;hops<=MAX_REDIRECTS;hops++){
            Request request;
            try{
                Request.Builder builder=new Request.Builder().url(url).header("User-Agent","LunaTV");
                if(sendCustom)for(Map.Entry<String,String> h:source.requestHeaders.entrySet()){
                    if(!allowedHeader(h.getKey()))throw new IllegalArgumentException("Unsupported header");
                    builder.header(h.getKey(),h.getValue());
                }
                request=builder.build();
            }catch(RuntimeException invalid){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
            try(Response response=client.newCall(request).execute()){
                int code=response.code();
                if(code==301||code==302||code==303||code==307||code==308){
                    String location=response.header("Location");
                    HttpUrl next=location==null?null:url.resolve(location);
                    if(next==null||hops==MAX_REDIRECTS||url.isHttps()&&!next.isHttps())
                        throw new SourceException(SourceException.Kind.REDIRECT,code);
                    // Never restore original credentials after an origin change.
                    sendCustom=sendCustom&&sameOrigin(url,next);
                    url=next;continue;
                }
                ResponseBody body=response.body();
                if(!response.isSuccessful()||body==null)throw new SourceException(SourceException.Kind.HTTP,code);
                Playlist result;
                try{
                    result=M3uParser.parsePlaylist(new BoundedReader(body.charStream(),characterLimit),url.toString());
                }catch(SourceException failure){throw failure;}
                catch(M3uParser.InvalidPlaylistException invalid){throw new SourceException(SourceException.Kind.INVALID_PLAYLIST);}
                if(result.channels.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
                return result;
            }catch(SourceException failure){throw failure;}
            catch(IOException network){throw new SourceException(SourceException.Kind.NETWORK);}
            catch(RuntimeException invalid){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
        }
        throw new SourceException(SourceException.Kind.REDIRECT);
    }
    private static boolean sameOrigin(HttpUrl a,HttpUrl b){
        return a.scheme().equals(b.scheme())&&a.host().equals(b.host())&&a.port()==b.port();
    }
    private static boolean allowedHeader(String name){
        if(name==null)return false;
        switch(name.toLowerCase(Locale.ROOT)){
            case "user-agent":case "referer":case "origin":case "authorization":case "cookie":return true;
            default:return false;
        }
    }
}
