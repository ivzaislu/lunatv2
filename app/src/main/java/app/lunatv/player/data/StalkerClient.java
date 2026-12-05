package app.lunatv.player.data;

import app.lunatv.player.model.Channel;
import app.lunatv.player.model.IptvSource;
import app.lunatv.player.model.Playlist;
import app.lunatv.player.model.ProviderCategory;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONObject;
import org.json.JSONException;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** One authorized portal configuration/session per instance. Blocking; use a worker thread. */
public final class StalkerClient implements SourceClient {
    public enum CatalogueMode { PAGED, ALL }
    private static final long LIMIT=32L*1024*1024;
    private static final int MAX_PAGES=12000, MAX_CHANNELS=100000;
    private static final int PAGE_RETRIES=2, PARALLEL_PAGES=4;
    private static final long PARALLEL_RESPONSE_LIMIT=2L*1024*1024;
    private static final java.util.concurrent.ScheduledExecutorService CANCEL=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"portal-cancel");t.setDaemon(true);return t;});
    private final OkHttpClient client;
    private final IptvSource configured;
    private HttpUrl endpoint;
    private final List<HttpUrl> handshakeEndpoints;
    private int endpointIndex;
    private final String mac;
    private final CatalogueMode mode;
    private String token;
    public StalkerClient(IptvSource source,String registeredMac,CatalogueMode mode)throws SourceException{
        this(new OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(45,TimeUnit.SECONDS)
            .callTimeout(90,TimeUnit.SECONDS).build(),source,registeredMac,mode);
    }
    StalkerClient(OkHttpClient client,IptvSource source,String registeredMac,CatalogueMode mode)throws SourceException{
        if(source==null||source.type!=IptvSource.Type.STALKER||mode==null||registeredMac==null||
            !registeredMac.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}"))
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        HttpUrl url=HttpUrl.parse(source.endpoint);
        if(url==null||!url.username().isEmpty()||!url.password().isEmpty()||url.query()!=null||url.fragment()!=null)
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        String path=url.encodedPath();
        HttpUrl browserBase=null;
        if(path.endsWith("/c/")||path.endsWith("/c")){
            HttpUrl trimmed=path.endsWith("/")?url.newBuilder().removePathSegment(url.pathSize()-1).build():url;
            browserBase=trimmed.newBuilder().removePathSegment(trimmed.pathSize()-1).build();
        }
        if(!path.endsWith("/portal.php")&&!path.endsWith("/server/load.php")){
            if(path.endsWith(".php"))throw new SourceException(SourceException.Kind.INVALID_SOURCE);
            if(url.pathSize()>1&&path.endsWith("/"))url=url.newBuilder().removePathSegment(url.pathSize()-1).build();
            url=url.newBuilder().addPathSegment("portal.php").build();
        }
        this.endpoint=url;this.configured=source;this.mode=mode;mac=registeredMac.toUpperCase(Locale.ROOT);
        List<HttpUrl> candidates=new ArrayList<>();candidates.add(url);
        if(browserBase!=null){
            candidates.add(browserBase.newBuilder().addPathSegment("portal.php").build());
            candidates.add(browserBase.newBuilder().addPathSegment("server").addPathSegment("load.php").build());
        }
        handshakeEndpoints=Collections.unmodifiableList(candidates);
        this.client=client.newBuilder().followRedirects(false).followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES).build();
    }
    @Override public IptvSource.Type type(){return IptvSource.Type.STALKER;}
    private void check(IptvSource source)throws SourceException{
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
        if(source==null||source.type!=type()||!configured.id.equals(source.id)||
            !configured.endpoint.equals(source.endpoint)||!configured.requestHeaders.equals(source.requestHeaders))
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
    }
    private String request(String type,String action,String bearer,Map<String,String> params)throws SourceException{return request(type,action,bearer,params,endpoint,LIMIT);}
    private String request(String type,String action,String bearer,Map<String,String> params,HttpUrl requestEndpoint,long responseLimit)throws SourceException{
        if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
        Request req;
        try{
            HttpUrl.Builder u=requestEndpoint.newBuilder().addQueryParameter("type",type)
                .addQueryParameter("action",action).addQueryParameter("JsHttpRequest","1-xml");
            for(Map.Entry<String,String> p:params.entrySet())u.addQueryParameter(p.getKey(),p.getValue());
            Request.Builder b=new Request.Builder().url(u.build()).header("User-Agent","LunaTV")
                .header("Accept","application/json").header("Cookie","mac="+mac.replace(":","%3A")+((type.equals("epg")||type.equals("tv_archive"))?"; timezone=UTC":""));
            for(Map.Entry<String,String> h:configured.requestHeaders.entrySet()){
                switch(h.getKey().toLowerCase(Locale.ROOT)){
                    case "user-agent":case "x-user-agent":case "referer":case "origin":
                        b.header(h.getKey(),h.getValue());break;
                    default:throw new IllegalArgumentException("Unsupported portal header");
                }
            }
            if(bearer!=null)b.header("Authorization","Bearer "+bearer);
            req=b.build();
        }catch(RuntimeException invalid){throw new SourceException(SourceException.Kind.INVALID_SOURCE);}
        okhttp3.Call call=client.newCall(req);Thread owner=Thread.currentThread();
        if(type.equals("epg")||type.equals("tv_archive"))call.timeout().timeout(15,TimeUnit.SECONDS);
        java.util.concurrent.ScheduledFuture<?> watcher=CANCEL.scheduleAtFixedRate(()->{if(owner.isInterrupted())call.cancel();},100,100,TimeUnit.MILLISECONDS);
        int code=0;String contentKind="unknown";
        try(Response res=call.execute()){
            code=res.code();
            if(code>=300&&code<400)throw new SourceException(SourceException.Kind.REDIRECT,code);
            if(code==401||code==403)throw new SourceException(SourceException.Kind.AUTHENTICATION,code);
            ResponseBody body=res.body();
            if(!res.isSuccessful()||body==null)throw new SourceException(SourceException.Kind.HTTP,code);
            contentKind=responseKind(body.contentType());
            Reader reader=new BoundedReader(body.charStream(),responseLimit);
            StringBuilder result=new StringBuilder();char[] buffer=new char[8192];int count;
            while((count=reader.read(buffer))!=-1){if(owner.isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);result.append(buffer,0,count);}
            String json=result.toString();
            if(json.length()<128&&json.trim().equalsIgnoreCase("Authorization failed."))throw new SourceException(SourceException.Kind.AUTHENTICATION);
            JSONObject root;
            try{root=new JSONObject(json);}
            catch(JSONException malformed){
                String repaired=escapeRawStringControls(json);
                if(repaired!=json){
                    try{root=new JSONObject(repaired);json=repaired;
                        diagnostic(false,requestContext(type,action,params)+" stage=decode recovered=quoted_controls");
                    }catch(JSONException stillInvalid){logDecode(type,action,params,code,contentKind,json,stillInvalid);throw new SourceException(SourceException.Kind.INVALID_RESPONSE,code);}
                }else{logDecode(type,action,params,code,contentKind,json,malformed);throw new SourceException(SourceException.Kind.INVALID_RESPONSE,code);}
            }
            Object payload=root.opt("js");
            String error=JsonFields.str(root,"error");
            if(payload instanceof JSONObject){
                JSONObject obj=(JSONObject)payload;
                error=JsonFields.first(JsonFields.str(obj,"error"),error);
            }
            String normalized=error.trim().toLowerCase(Locale.ROOT);
            if(normalized.equals("not authorized")||normalized.equals("authorization failed")||
                normalized.equals("invalid token")||normalized.equals("token expired")||
                normalized.equals("unauthorized"))throw new SourceException(SourceException.Kind.AUTHENTICATION);
            return json;
        }catch(SourceException ex){diagnostic(true,requestContext(type,action,params)+" result="+ex.kind+" http="+(ex.status>0?ex.status:code));throw ex;}
        catch(IOException ex){SourceException.Kind kind=Thread.currentThread().isInterrupted()?SourceException.Kind.CANCELLED:SourceException.Kind.NETWORK;diagnostic(true,requestContext(type,action,params)+" result="+kind+" http="+code);throw new SourceException(kind);}
        catch(RuntimeException ex){diagnostic(true,requestContext(type,action,params)+" stage=transport result=INVALID_RESPONSE http="+code);throw new SourceException(SourceException.Kind.INVALID_RESPONSE,code);}
        finally{watcher.cancel(false);}
    }
    static void diagnostic(boolean warning,String message){
        try{if(warning)android.util.Log.w("LunaStalker",message);else android.util.Log.i("LunaStalker",message);}
        catch(RuntimeException unavailable){/* Plain JVM unit tests have no Android logger. */}
    }
    private String requestContext(String type,String action,Map<String,String> params){
        String page=params.get("p");
        return "source="+Integer.toHexString(configured.id.hashCode())+" api="+type+"/"+action+" endpointVariant="+(endpointIndex+1)+(page!=null&&page.matches("[0-9]{1,6}")?" page="+page:"");
    }
    private static String responseKind(okhttp3.MediaType type){
        if(type==null)return "unknown";
        String subtype=type.subtype().toLowerCase(Locale.ROOT);
        if(subtype.equals("json")||subtype.endsWith("+json"))return "json";
        if(subtype.equals("html"))return "html";
        if(type.type().equals("text"))return "text";
        return "other";
    }
    static String responseShape(String value){
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);if(Character.isWhitespace(c)||c=='\uFEFF')continue;
            if(c=='{')return "object";if(c=='[')return "array";if(c=='<')return "markup";if(c=='\"')return "string";
            return "other";
        }
        return "empty";
    }
    private void logDecode(String type,String action,Map<String,String> params,int code,String contentKind,String json,JSONException error){
        // Never log parser exception messages: they can include the complete provider response.
        String message=error.getMessage();String reason="syntax";
        if(message!=null){String lower=message.substring(0,Math.min(96,message.length())).toLowerCase(Locale.ROOT);
            if(lower.startsWith("unterminated")||lower.startsWith("end of input")||lower.startsWith("unexpected end"))reason="unterminated";
            else if(lower.startsWith("expected")||lower.startsWith("a jsonobject text must begin"))reason="unexpected_token";
            else if(lower.startsWith("illegal escape")||lower.startsWith("illegal character"))reason="escape_or_character";
        }
        diagnostic(true,requestContext(type,action,params)+" stage=decode http="+code+" content="+contentKind+" shape="+responseShape(json)+" chars="+json.length()+" reason="+reason);
    }
    /** Repair only unescaped C0 characters inside double-quoted JSON strings. No bytes
     * are discarded and no missing delimiters, rows, or fields are synthesized. */
    static String escapeRawStringControls(String json){
        if(!"object".equals(responseShape(json)))return json;
        StringBuilder out=null;boolean quoted=false,escaped=false;int copied=0;
        for(int i=0;i<json.length();i++){
            char c=json.charAt(i);
            if(quoted&&escaped){escaped=false;continue;}
            if(quoted&&c=='\\'){escaped=true;continue;}
            if(c=='\"'){quoted=!quoted;continue;}
            if(quoted&&c<32){
                if(out==null)out=new StringBuilder(json.length());
                out.append(json,copied,i).append("\\u00").append("0123456789abcdef".charAt(c>>4)).append("0123456789abcdef".charAt(c&15));copied=i+1;
            }
        }
        if(out==null)return json;return out.append(json,copied,json.length()).toString();
    }
    private void logRequestFailure(String type,String action,SourceException.Kind kind,int http){
        diagnostic(true,"source="+Integer.toHexString(configured.id.hashCode())+" api="+type+"/"+action+" endpointVariant="+(endpointIndex+1)+" result="+kind+" http="+http);
    }
    private String handshake()throws SourceException,JSONException{
        // Try only fixed same-origin API paths derived from a browser /c/ URL, before obtaining a token.
        for(;;){
            try{return StalkerParser.token(request("stb","handshake",null,Collections.singletonMap("token","")));}
            catch(SourceException failure){
                boolean wrongPath=failure.kind==SourceException.Kind.INVALID_RESPONSE||failure.kind==SourceException.Kind.HTTP&&(failure.status==404||failure.status==405||failure.status==501);
                if(!wrongPath||endpointIndex+1>=handshakeEndpoints.size())throw failure;
                endpoint=handshakeEndpoints.get(++endpointIndex);
                diagnostic(false,"source="+Integer.toHexString(configured.id.hashCode())+" stage=handshake alternativeEndpoint="+(endpointIndex+1));
            }
        }
    }
    synchronized boolean authenticated(){return token!=null;}
    private void authenticate()throws SourceException{
        token=null;
        String next;
        try{
            next=handshake();
            if(next.trim().isEmpty())throw new JSONException("Empty token");
            JSONObject profile=new JSONObject(request("stb","get_profile",next,Collections.emptyMap())).optJSONObject("js");
            if(profile==null||profile.length()==0)throw new SourceException(SourceException.Kind.AUTHENTICATION);
            if((profile.has("auth")&&!JsonFields.flag(profile,"auth"))||JsonFields.flag(profile,"blocked")||
                "1".equals(JsonFields.str(profile,"not_valid_token")))
                throw new SourceException(SourceException.Kind.AUTHENTICATION);
            if(!JsonFields.str(profile,"error").isEmpty()&&!"0".equals(JsonFields.str(profile,"error")))
                throw new SourceException(SourceException.Kind.AUTHENTICATION);
            token=next;diagnostic(false,"source="+Integer.toHexString(configured.id.hashCode())+" stage=profile verified endpointVariant="+(endpointIndex+1));
        }catch(JSONException ex){logRequestFailure("stb","handshake/profile",SourceException.Kind.AUTHENTICATION,0);throw new SourceException(SourceException.Kind.AUTHENTICATION);}
    }
    public synchronized void invalidate(){token=null;}
    private String authorized(String type,String action,Map<String,String> params)throws SourceException{
        if(token==null)authenticate();
        try{return request(type,action,token,params);}
        catch(SourceException ex){
            if(ex.kind!=SourceException.Kind.AUTHENTICATION)throw ex;
            authenticate();
            try{return request(type,action,token,params);}
            catch(SourceException second){
                if(second.kind==SourceException.Kind.AUTHENTICATION)token=null;
                throw second;
            }
        }
    }
    private String catalogueRequest(String type,String action,Map<String,String> params,int[] budget)throws SourceException{
        return catalogueRequest(type,action,params,budget,0);
    }
    private String catalogueRequest(String type,String action,Map<String,String> params,int[] budget,int attemptStart)throws SourceException{
        for(int attempt=attemptStart;;attempt++){
            if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
            if(budget[0]--<=0)throw new SourceException(SourceException.Kind.TOO_LARGE);
            try{return authorized(type,action,params);}
            catch(SourceException failure){
                // Only retry a read-only paged catalogue request that returned an undecodable 200.
                // No retry on denial, redirect, inconsistent page counts or unsupported actions.
                if(!"get_ordered_list".equals(action)||failure.kind!=SourceException.Kind.INVALID_RESPONSE||failure.status!=200||attempt>=PAGE_RETRIES)throw failure;
                diagnostic(true,requestContext(type,action,params)+" stage=retry samePage attempt="+(attempt+1)+"/"+PAGE_RETRIES);
                try{Thread.sleep(500L*(attempt+1));}catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new SourceException(SourceException.Kind.CANCELLED);}
            }
        }
    }
    /** Fan out only after an authoritative first-page count. The calling thread owns the
     * session, budget, ordering, parser validation and SQLite publication. Worker calls use
     * the same immutable token/endpoint snapshot and cannot initiate handshakes. */
    private final class PageWindow implements AutoCloseable {
        private final String type,key,value;
        private final int[] budget;
        private final boolean enabled;
        private int lastPage,width=PARALLEL_PAGES;
        private java.util.concurrent.ExecutorService pool;
        private final Map<Integer,java.util.concurrent.Future<String>> pending=new LinkedHashMap<>();
        private final Map<Integer,String> replies=new LinkedHashMap<>();
        private final Map<Integer,SourceException> failures=new LinkedHashMap<>();
        PageWindow(String type,String key,String value,int[] budget,boolean enabled){
            this.type=type;this.key=key;this.value=value;this.budget=budget;this.enabled=enabled;
        }
        private Map<String,String> params(int page){
            Map<String,String> p=new LinkedHashMap<>();p.put(key,value);p.put("p",Integer.toString(page));return p;
        }
        void first(StalkerParser.Page<?> page){
            if(!enabled||!page.explicitPaging||page.pageSize<=0||page.rawCount!=page.pageSize||page.totalItems<=page.rawCount)return;
            long count=((long)page.totalItems+page.pageSize-1)/page.pageSize;
            if(count<=MAX_PAGES)lastPage=(int)count;
        }
        String get(int page)throws SourceException{
            if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
            if(!replies.containsKey(page)&&!failures.containsKey(page)&&page>1&&page<lastPage&&width>1&&budget[0]>1)fill(page);
            String ready=replies.remove(page);
            if(ready!=null)return ready;
            SourceException failure=failures.remove(page);
            if(failure==null)return catalogueRequest(type,"get_ordered_list",params(page),budget);
            if(failure.kind==SourceException.Kind.CANCELLED)throw failure;
            // Do not immediately retry explicit server overload, denial/redirect or unsupported API.
            // A stale token is renewed by the owner only after all concurrent calls have finished.
            if(failure.kind==SourceException.Kind.AUTHENTICATION){
                authenticate();return catalogueRequest(type,"get_ordered_list",params(page),budget);
            }
            if(failure.kind==SourceException.Kind.INVALID_RESPONSE&&failure.status==200){
                diagnostic(true,requestContext(type,"get_ordered_list",params(page))+" stage=retry samePage attempt=1/"+PAGE_RETRIES);
                try{Thread.sleep(500L);}catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new SourceException(SourceException.Kind.CANCELLED);}
                return catalogueRequest(type,"get_ordered_list",params(page),budget,1);
            }
            if(failure.kind==SourceException.Kind.TOO_LARGE||failure.kind==SourceException.Kind.NETWORK)
                return catalogueRequest(type,"get_ordered_list",params(page),budget);
            throw failure;
        }
        private void fill(int first)throws SourceException{
            int n=Math.min(width,Math.min(lastPage-first+1,budget[0]));
            if(n<2)return;
            if(pool==null)pool=java.util.concurrent.Executors.newFixedThreadPool(PARALLEL_PAGES,r->{Thread t=new Thread(r,"stalker-page");t.setDaemon(true);return t;});
            String bearer=token;HttpUrl target=endpoint;
            budget[0]-=n;
            for(int i=0;i<n;i++){
                final int page=first+i;
                pending.put(page,pool.submit(()->request(type,"get_ordered_list",bearer,params(page),target,PARALLEL_RESPONSE_LIMIT)));
            }
            try{
                for(Map.Entry<Integer,java.util.concurrent.Future<String>> entry:pending.entrySet()){
                    try{replies.put(entry.getKey(),entry.getValue().get());}
                    catch(java.util.concurrent.ExecutionException ex){
                        Throwable cause=ex.getCause();
                        SourceException failure=cause instanceof SourceException?(SourceException)cause:new SourceException(SourceException.Kind.NETWORK);
                        failures.put(entry.getKey(),failure);width=1;
                    }
                }
            }catch(InterruptedException ex){
                Thread.currentThread().interrupt();throw new SourceException(SourceException.Kind.CANCELLED);
            }finally{
                for(java.util.concurrent.Future<String> future:pending.values())if(!future.isDone())future.cancel(true);
                pending.clear();
            }
            if(width==1)diagnostic(true,"source="+Integer.toHexString(configured.id.hashCode())+" api="+type+"/get_ordered_list stage=parallel fallback=serial");
        }
        @Override public void close(){
            for(java.util.concurrent.Future<String> future:pending.values())future.cancel(true);
            pending.clear();replies.clear();failures.clear();if(pool!=null)pool.shutdownNow();
        }
    }
    public synchronized List<ProviderCategory> liveCategories(IptvSource source)throws SourceException{
        check(source);
        try{return Collections.unmodifiableList(StalkerParser.categories(authorized("itv","get_genres",Collections.emptyMap())));}
        catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    private static boolean liveFallback(SourceException failure){
        // A malformed/unsupported/empty response may mean a different API; inconsistent pages
        // must never be treated as a successful partial import.
        return failure.kind!=SourceException.Kind.INCOMPLETE_CATALOGUE&&StalkerCataloguePolicy.categoryFallback(failure);
    }
    @Override public synchronized Playlist fetch(IptvSource source)throws SourceException{return fetch(source,null);}
    synchronized Playlist fetch(IptvSource source,Map<String,Channel> verified)throws SourceException{
        check(source);List<ProviderCategory> categories;
        try{categories=liveCategories(source);}
        catch(SourceException failure){
            if(!liveFallback(failure))throw failure;
            diagnostic(true,"source="+Integer.toHexString(source.id.hashCode())+" kind=LIVE genres="+failure.kind);
            categories=Collections.emptyList();
        }
        int[] budget={MAX_PAGES};SourceException first;
        try{return livePlaylist(livePages(source,categories,mode,"*",budget,verified));}
        catch(SourceException failure){
            if(!liveFallback(failure)&&!(mode==CatalogueMode.ALL&&failure.kind==SourceException.Kind.INCOMPLETE_CATALOGUE))throw failure;
            first=failure;
        }
        CatalogueMode alternative=mode==CatalogueMode.PAGED?CatalogueMode.ALL:CatalogueMode.PAGED;
        diagnostic(true,"source="+Integer.toHexString(source.id.hashCode())+" kind=LIVE preferred="+mode+" result="+first.kind+" fallback="+alternative);
        try{return livePlaylist(livePages(source,categories,alternative,"*",budget,verified));}
        catch(SourceException failure){
            if((!liveFallback(failure)&&!(alternative==CatalogueMode.ALL&&failure.kind==SourceException.Kind.INCOMPLETE_CATALOGUE))||categories.isEmpty())throw failure;
            diagnostic(true,"source="+Integer.toHexString(source.id.hashCode())+" kind=LIVE wildcard="+failure.kind+" fallback=genres");
        }
        if(categories.size()>10000)throw new SourceException(SourceException.Kind.TOO_LARGE);
        Map<String,Channel> combined=new LinkedHashMap<>();java.util.Set<String> seen=new java.util.HashSet<>();
        SourceException incomplete=null;
        for(ProviderCategory category:categories){
            if(!seen.add(category.id))continue;
            List<Channel> part;
            try{part=livePages(source,categories,CatalogueMode.PAGED,category.id,budget,verified);}
            catch(SourceException failure){
                if(verified==null||!StalkerCataloguePolicy.categoryFallback(failure))throw failure;
                if(incomplete==null)incomplete=failure;
                diagnostic(true,"source="+Integer.toHexString(source.id.hashCode())+" kind=LIVE genreFailed="+seen.size()+"/"+categories.size()+" result="+failure.kind+" verified="+verified.size());continue;
            }
            for(Channel c:part){
                Channel old=combined.get(c.providerId);
                if(old!=null){
                    if(!old.name.equals(c.name)||!old.attributes.get("stalker_cmd").equals(c.attributes.get("stalker_cmd")))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                    continue;
                }
                if(combined.size()>=MAX_CHANNELS)throw new SourceException(SourceException.Kind.TOO_LARGE);
                combined.put(c.providerId,c);
            }
            diagnostic(false,"source="+Integer.toHexString(source.id.hashCode())+" kind=LIVE genresDone="+seen.size()+"/"+categories.size()+" items="+combined.size());
        }
        if(incomplete!=null)throw incomplete;
        return livePlaylist(new ArrayList<>(combined.values()));
    }
    private Playlist livePlaylist(List<Channel> channels)throws SourceException{
        if(channels.isEmpty())throw new SourceException(SourceException.Kind.EMPTY_PLAYLIST);
        return new Playlist(channels,Collections.emptyList(),Collections.emptyMap());
    }
    private List<Channel> livePages(IptvSource source,List<ProviderCategory> categories,CatalogueMode strategy,String genre,int[] budget,Map<String,Channel> verified)throws SourceException{
        Map<String,Channel> channels=new LinkedHashMap<>();
        try(PageWindow window=new PageWindow("itv","genre",genre,budget,verified!=null&&strategy==CatalogueMode.PAGED)){
            int expected=-1,rawCount=0;
            for(int page=1;page<=MAX_PAGES;page++){
                check(source);
                Map<String,String> params=new LinkedHashMap<>();
                if(strategy==CatalogueMode.PAGED){params.put("genre",genre);params.put("p",Integer.toString(page));}
                String action=strategy==CatalogueMode.PAGED?"get_ordered_list":"get_all_channels";
                StalkerParser.Page<Channel> result=StalkerParser.channels(strategy==CatalogueMode.PAGED?window.get(page):catalogueRequest("itv",action,params,budget),categories);
                if(expected<0)expected=result.totalItems;
                if(expected<0||expected>MAX_CHANNELS)throw new SourceException(SourceException.Kind.TOO_LARGE);
                if(result.totalItems!=expected||result.rawCount!=result.items.size()||
                    (result.rawCount==0&&rawCount<expected))
                    throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                for(Channel c:result.items){
                    String cmd=c.attributes.get("stalker_cmd");
                    if(cmd==null||cmd.trim().isEmpty()||channels.containsKey(c.providerId))
                        throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                    Map<String,String> attrs=new LinkedHashMap<>(c.attributes);attrs.put("source_id",source.id);
                    String group=c.group;
                    if(group.isEmpty()&&!"*".equals(genre))for(ProviderCategory category:categories)if(category.id.equals(genre)){group=category.name;attrs.put("category_id",genre);break;}
                    channels.put(c.providerId,new Channel(c.name,"",group,c.tvgId,c.logo,c.providerId,c.number,
                        c.catchup,c.catchupSource,c.catchupDays,c.headers,attrs));
                }
                rawCount+=result.rawCount;
                if(rawCount>expected)throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                if(verified!=null)for(Channel c:result.items){if(verified.size()>=MAX_CHANNELS&&!verified.containsKey(c.providerId))throw new SourceException(SourceException.Kind.TOO_LARGE);verified.putIfAbsent(c.providerId,channels.get(c.providerId));}
                CatalogueProgress.publish(CatalogueProgress.Stage.LIVE,"*".equals(genre)?rawCount:verified==null?rawCount:verified.size(),"*".equals(genre)?expected:-1);
                if(page==1||page%50==0||rawCount==expected)diagnostic(false,"source="+Integer.toHexString(source.id.hashCode())+" kind=LIVE strategy="+strategy+" scope="+("*".equals(genre)?"all":"genre")+" page="+page+" rows="+rawCount+"/"+expected);
                if(rawCount==expected)return new ArrayList<>(channels.values());
                if(page==1)window.first(result);
                if(strategy==CatalogueMode.ALL)throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
            }
            throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
        }catch(JSONException ex){logRequestFailure("itv",strategy==CatalogueMode.PAGED?"get_ordered_list":"get_all_channels",SourceException.Kind.INVALID_RESPONSE,0);throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public synchronized List<ProviderCategory> movieCategories(IptvSource source)throws SourceException{
        check(source);
        try{return StalkerParser.categories(authorized("vod","get_categories",Collections.emptyMap()));}
        catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public synchronized List<app.lunatv.player.model.MediaEntry> movies(IptvSource source)throws SourceException{
        return movies(source,Collections.emptyList());
    }
    public synchronized List<app.lunatv.player.model.MediaEntry> series(IptvSource source)throws SourceException{return series(source,Collections.emptyList());}
    public synchronized List<app.lunatv.player.model.MediaEntry> movies(IptvSource source,List<ProviderCategory> categories)throws SourceException{return mediaCatalogue(source,false,categories,null);}
    public synchronized List<app.lunatv.player.model.MediaEntry> series(IptvSource source,List<ProviderCategory> categories)throws SourceException{return mediaCatalogue(source,true,categories,null);}
    synchronized List<app.lunatv.player.model.MediaEntry> importMedia(IptvSource source,boolean series,List<ProviderCategory> categories,Map<String,app.lunatv.player.model.MediaEntry> verified)throws SourceException{return mediaCatalogue(source,series,categories,verified);}
    private List<app.lunatv.player.model.MediaEntry> mediaCatalogue(IptvSource source,boolean series,List<ProviderCategory> categories,Map<String,app.lunatv.player.model.MediaEntry> verified)throws SourceException{
        check(source);
        String tag=Integer.toHexString(source.id.hashCode()),kind=series?"SERIES":"MOVIE";
        try{
            List<app.lunatv.player.model.MediaEntry> all=mediaPages(series,"*",new int[]{MAX_PAGES},verified);
            if(!all.isEmpty()||categories.isEmpty())return all;
            diagnostic(false,"source="+tag+" kind="+kind+" wildcard empty; category fallback");
        }catch(SourceException failure){
            if(categories.isEmpty()||!StalkerCataloguePolicy.categoryFallback(failure))throw failure;
            diagnostic(true,"source="+tag+" kind="+kind+" wildcard="+failure.kind+" http="+failure.status+"; category fallback");
        }
        // Some authorized portals do not implement category="*". Require a complete scan of every listed category.
        Map<String,app.lunatv.player.model.MediaEntry> combined=new LinkedHashMap<>();
        java.util.Set<String> seen=new java.util.HashSet<>();int[] budget={MAX_PAGES};
        if(categories.size()>10000)throw new SourceException(SourceException.Kind.TOO_LARGE);
        SourceException incomplete=null;
        for(ProviderCategory category:categories){
            if(!seen.add(category.id))continue;
            List<app.lunatv.player.model.MediaEntry> part;
            try{part=mediaPages(series,category.id,budget,verified);}
            catch(SourceException failure){
                if(verified==null||!StalkerCataloguePolicy.categoryFallback(failure))throw failure;
                if(incomplete==null)incomplete=failure;
                diagnostic(true,"source="+tag+" kind="+kind+" categoryFailed="+seen.size()+"/"+categories.size()+" result="+failure.kind+" verified="+verified.size());continue;
            }
            for(app.lunatv.player.model.MediaEntry item:part){
                app.lunatv.player.model.MediaEntry previous=combined.get(item.id);
                if(previous!=null){
                    if(!previous.command.equals(item.command)||!previous.name.equals(item.name))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                    continue;
                }
                if(combined.size()>=MAX_CHANNELS)throw new SourceException(SourceException.Kind.TOO_LARGE);
                if(item.categoryId.isEmpty())item=new app.lunatv.player.model.MediaEntry(item.kind,item.id,item.name,category.id,item.poster,item.plot,item.extension,item.url,item.seriesId,item.season,item.episode,item.command,item.headers,item.metadata);
                combined.put(item.id,item);
            }
            diagnostic(false,"source="+tag+" kind="+kind+" categoriesDone="+seen.size()+"/"+categories.size()+" items="+combined.size());
        }
        if(incomplete!=null)throw incomplete;
        return new ArrayList<>(combined.values());
    }
    private List<app.lunatv.player.model.MediaEntry> mediaPages(boolean series,String category,int[] budget,Map<String,app.lunatv.player.model.MediaEntry> verified)throws SourceException{
        Map<String,app.lunatv.player.model.MediaEntry> out=new LinkedHashMap<>();int expected=-1,count=0;
        try(PageWindow window=new PageWindow(series?"series":"vod","category",category,budget,verified!=null)){
            for(int page=1;page<=MAX_PAGES;page++){
                if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
                StalkerParser.Page<app.lunatv.player.model.MediaEntry> rows=StalkerParser.media(window.get(page),series?app.lunatv.player.model.MediaEntry.Kind.SERIES:app.lunatv.player.model.MediaEntry.Kind.MOVIE);
                if(expected<0)expected=rows.totalItems;
                if(expected<0||expected>MAX_CHANNELS)throw new SourceException(SourceException.Kind.TOO_LARGE);
                if(rows.totalItems!=expected||rows.items.size()!=rows.rawCount||(rows.rawCount==0&&count<expected))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                for(app.lunatv.player.model.MediaEntry e:rows.items){
                    if((!series&&e.command.trim().isEmpty())||out.put(e.id,e)!=null)throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                }
                count+=rows.rawCount;if(count>expected)throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                if(verified!=null)for(app.lunatv.player.model.MediaEntry item:rows.items){
                    if(item.categoryId.isEmpty()&&!"*".equals(category))item=new app.lunatv.player.model.MediaEntry(item.kind,item.id,item.name,category,item.poster,item.plot,item.extension,item.url,item.seriesId,item.season,item.episode,item.command,item.headers,item.metadata);
                    if(verified.size()>=MAX_CHANNELS&&!verified.containsKey(item.id))throw new SourceException(SourceException.Kind.TOO_LARGE);verified.putIfAbsent(item.id,item);
                }
                CatalogueProgress.publish(series?CatalogueProgress.Stage.SERIES:CatalogueProgress.Stage.MOVIE,"*".equals(category)?count:verified==null?count:verified.size(),"*".equals(category)?expected:-1);
                if(page==1||page%50==0||count==expected)diagnostic(false,"source="+Integer.toHexString(configured.id.hashCode())+" kind="+(series?"SERIES":"MOVIE")+" scope="+("*".equals(category)?"all":"category")+" page="+page+" rows="+count+"/"+expected);
                if(count==expected)return new ArrayList<>(out.values());
                if(page==1)window.first(rows);
            }
            throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
        }catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public synchronized List<ProviderCategory> seriesCategories(IptvSource source)throws SourceException{
        check(source);try{return StalkerParser.categories(authorized("series","get_categories",Collections.emptyMap()));}
        catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public synchronized List<app.lunatv.player.model.MediaEntry> episodes(IptvSource source,String parent)throws SourceException{
        check(source);if(parent==null||parent.trim().isEmpty())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        List<app.lunatv.player.model.MediaEntry> out=new ArrayList<>();java.util.Set<String> ids=new java.util.HashSet<>();
        int count=0,expected=-1;int[] budget={MAX_PAGES};
        try{
            for(int page=1;page<=MAX_PAGES;page++){
                if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
                Map<String,String> params=new LinkedHashMap<>();params.put("movie_id",parent);params.put("p",Integer.toString(page));
                String json=catalogueRequest("series","get_ordered_list",params,budget);
                JSONObject body=new JSONObject(json).getJSONObject("js");org.json.JSONArray rows=body.getJSONArray("data");
                int total=body.getInt("total_items");if(expected<0)expected=total;
                if(total!=expected||total<0||total>MAX_CHANNELS||(rows.length()==0&&count<expected))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                List<app.lunatv.player.model.MediaEntry> entries=StalkerParser.seriesEpisodes(json,parent);
                for(app.lunatv.player.model.MediaEntry e:entries){if(!ids.add(e.id))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);out.add(e);}
                if(out.size()>MAX_CHANNELS)throw new SourceException(SourceException.Kind.TOO_LARGE);
                count+=rows.length();if(count>expected)throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                if(count==expected)return out;
            }
            throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
        }catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public synchronized String resolveArchive(IptvSource source,Channel channel,long start,long end)throws SourceException{
        check(source);
        if(channel==null||start<0||end<=start||start%1000!=0||end%1000!=0||!source.id.equals(channel.attributes.get("source_id"))||!channel.providerId.matches("[0-9]+"))throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        java.text.SimpleDateFormat date=new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.ROOT);date.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        int requests=0;long begun=System.nanoTime();
        try{
            for(int day:new int[]{0,-1,1}){
                String calendar=date.format(new java.util.Date(start+day*86400000L));int total=-1,count=0;java.util.Set<String> ids=new java.util.HashSet<>();
                for(int page=1;page<=32;page++){
                    if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);
                    if(++requests>32||System.nanoTime()-begun>TimeUnit.SECONDS.toNanos(30))throw new SourceException(SourceException.Kind.TOO_LARGE);
                    Map<String,String> params=new LinkedHashMap<>();params.put("ch_id",channel.providerId);params.put("date",calendar);params.put("p",Integer.toString(page));
                    JSONObject root=new JSONObject(authorized("epg","get_simple_data_table",params)).getJSONObject("js");org.json.JSONArray rows=root.getJSONArray("data");int expected=root.getInt("total_items");
                    if(total<0)total=expected;
                    if(expected!=total||total<0||total>2000||(rows.length()==0&&count<total))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                    String match=null;
                    for(int n=0;n<rows.length();n++){
                        JSONObject row=rows.getJSONObject(n);String id=JsonFields.str(row,"id");
                        if(id.isEmpty()||!ids.add(id))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                        if(row.optLong("start_timestamp",-1)==start/1000&&row.optLong("stop_timestamp",-1)==end/1000&&channel.providerId.equals(JsonFields.str(row,"ch_id"))&&JsonFields.flag(row,"mark_archive")){
                            if(match!=null||!id.matches("[A-Za-z0-9_-]{1,256}"))throw new SourceException(SourceException.Kind.INVALID_RESPONSE);match=id;
                        }
                    }
                    count+=rows.length();if(count>total)throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                    if(match!=null){
                        String link=StalkerParser.resolvedLink(authorized("tv_archive","create_link",Collections.singletonMap("cmd","auto /media/"+match+".mpg")));
                        HttpUrl url=HttpUrl.parse(link);if(url==null||!url.username().isEmpty()||!url.password().isEmpty())throw new SourceException(SourceException.Kind.INVALID_RESPONSE);return link;
                    }
                    if(count==total)break;
                }
            }
            throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
        }catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    public synchronized String resolveMovie(IptvSource source,String command)throws SourceException{
        return resolveMedia(source,command,0);
    }
    public synchronized String resolveMedia(IptvSource source,String command,int episode)throws SourceException{
        check(source);if(command==null||command.trim().isEmpty())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        try{
            Map<String,String> params=new LinkedHashMap<>();params.put("cmd",command);if(episode>0)params.put("series",Integer.toString(episode));
            String link=StalkerParser.resolvedLink(authorized("vod","create_link",params));
            HttpUrl url=HttpUrl.parse(link);
            if(url==null||!url.username().isEmpty()||!url.password().isEmpty())throw new SourceException(SourceException.Kind.INVALID_RESPONSE);
            return link;
        }catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
    /** Returns the current HTTP(S) playback URL, never executes the portal command.
     *  Session headers are not passed to the stream host.
     */
    public synchronized String resolve(IptvSource source,Channel channel)throws SourceException{
        check(source);
        if(channel==null||!source.id.equals(channel.attributes.get("source_id")))
            throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        String cmd=channel.attributes.get("stalker_cmd");
        if(cmd==null||cmd.trim().isEmpty())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        try{
            String link=StalkerParser.resolvedLink(authorized("itv","create_link",Collections.singletonMap("cmd",cmd)));
            HttpUrl parsed=HttpUrl.parse(link);
            if(parsed==null||!parsed.username().isEmpty()||!parsed.password().isEmpty())
                throw new SourceException(SourceException.Kind.INVALID_RESPONSE);
            return link;
        }catch(JSONException ex){throw new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    }
}
