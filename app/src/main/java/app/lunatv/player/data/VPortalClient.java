package app.lunatv.player.data;

import app.lunatv.player.model.*;
import app.lunatv.player.playback.VodQuality;
import okhttp3.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Blocking, bounded JSON transport and catalogue traversal. No portal keys in errors or stream headers. */
public final class VPortalClient {
    private static final ScheduledExecutorService CANCEL=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"vportal-cancel");t.setDaemon(true);return t;});
    private final SourceConfiguration config;
    private final OkHttpClient http;
    private static final int MAX_REQUESTS=12000, MAX_ROWS=100000, PAGE_LIMIT=300;
    private static final long MAX_CHARACTERS=256L*1024*1024;
    private int pages,rows;private long characters;
    public VPortalClient(SourceConfiguration config)throws SourceException{this(config,new OkHttpClient());}
    VPortalClient(SourceConfiguration config,OkHttpClient http)throws SourceException{
        VPortalLink.validate(config);this.config=config;
        this.http=http.newBuilder().followRedirects(false).followSslRedirects(false).cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(15,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS).callTimeout(30,TimeUnit.SECONDS).build();
    }
    static void diagnostic(boolean warning,String message){
        try{if(warning)android.util.Log.w("LunaVPortal",message);else android.util.Log.i("LunaVPortal",message);}
        catch(RuntimeException unavailable){/* Plain JVM unit tests have no Android logger. */}
    }
    private String tag(){return "source="+Integer.toHexString(config.source.id.hashCode());}
    private static String safeType(String type){switch(type){case "videoportal":case "category":case "multistream":case "stream":case "error":return type;default:return "unknown";}}
    private static SourceException invalid(){return new SourceException(SourceException.Kind.INVALID_RESPONSE);}
    private static void interrupted()throws SourceException{if(Thread.currentThread().isInterrupted())throw new SourceException(SourceException.Kind.CANCELLED);}
    private JSONObject request(JSONObject params)throws SourceException{
        interrupted();if(++pages>MAX_REQUESTS){diagnostic(true,tag()+" stage=budget limit=requests count="+pages);throw new SourceException(SourceException.Kind.TOO_LARGE);}
        int code=0;long start=System.nanoTime();
        String scope=params.length()==0?"root":params.has("cursor")||params.has("offset")||params.has("page")?"page":"content";
        diagnostic(false,tag()+" stage=request scope="+scope+" request="+pages);
        try{
            JSONObject body=new JSONObject(params.toString());body.put("app","LunaTV");body.put("key",config.password);
            Request req=new Request.Builder().url(config.source.endpoint).post(RequestBody.create(MediaType.parse("application/json; charset=utf-8"),body.toString()))
                .header("User-Agent","LunaTV").header("Accept","application/json").build();
            Call call=http.newCall(req);Thread owner=Thread.currentThread();
            ScheduledFuture<?> watcher=CANCEL.scheduleAtFixedRate(()->{if(owner.isInterrupted())call.cancel();},100,100,TimeUnit.MILLISECONDS);
            try(Response response=call.execute()){
                code=response.code();
                if(code>=300&&code<400)throw new SourceException(SourceException.Kind.REDIRECT,code);
                if(code==401||code==403)throw new SourceException(SourceException.Kind.AUTHENTICATION,code);
                if(!response.isSuccessful()||response.body()==null)throw new SourceException(SourceException.Kind.HTTP,code);
                Reader reader=new BoundedReader(response.body().charStream(),8L*1024*1024);StringBuilder text=new StringBuilder();char[] buffer=new char[8192];int n;
                while((n=reader.read(buffer))!=-1){interrupted();characters+=n;if(characters>MAX_CHARACTERS){diagnostic(true,tag()+" stage=budget limit=characters count="+characters);throw new SourceException(SourceException.Kind.TOO_LARGE);}text.append(buffer,0,n);}
                JSONObject result=new JSONObject(text.toString());String type=safeType(result.optString("type"));JSONArray items=result.optJSONArray("items");
                diagnostic(false,tag()+" stage=response http="+code+" type="+type+" rows="+(items==null?-1:items.length())+" truncated="+result.optBoolean("truncated")+" ms="+((System.nanoTime()-start)/1000000));
                if("error".equals(type))throw new SourceException(SourceException.Kind.INVALID_RESPONSE,code);return result;
            }finally{watcher.cancel(false);}
        }catch(SourceException ex){diagnostic(true,tag()+" stage=request result="+ex.kind+" http="+(ex.status>0?ex.status:code));throw ex;}
        catch(IOException ex){SourceException.Kind kind=Thread.currentThread().isInterrupted()?SourceException.Kind.CANCELLED:SourceException.Kind.NETWORK;diagnostic(true,tag()+" stage=request result="+kind+" http="+code);throw new SourceException(kind);}
        catch(JSONException|IllegalArgumentException ex){diagnostic(true,tag()+" stage=decode result=INVALID_RESPONSE http="+code);throw new SourceException(SourceException.Kind.INVALID_RESPONSE,code);}
    }
    private static String canonical(JSONObject object)throws JSONException{return canonicalValue(object,0);}
    private static String canonicalValue(Object value,int depth)throws JSONException{
        if(depth>32)throw new JSONException("Request nesting too deep");
        if(value instanceof JSONObject){
            JSONObject object=(JSONObject)value;TreeSet<String> keys=new TreeSet<>();Iterator<String> it=object.keys();while(it.hasNext())keys.add(it.next());
            StringBuilder result=new StringBuilder("{");boolean first=true;
            for(String key:keys){if(!first)result.append(',');first=false;result.append(JSONObject.quote(key)).append(':').append(canonicalValue(object.get(key),depth+1));}
            return result.append('}').toString();
        }
        if(value instanceof JSONArray){JSONArray array=(JSONArray)value;StringBuilder result=new StringBuilder("[");for(int i=0;i<array.length();i++){if(i>0)result.append(',');result.append(canonicalValue(array.get(i),depth+1));}return result.append(']').toString();}
        if(value==null||value==JSONObject.NULL)return "null";
        return value instanceof String?JSONObject.quote((String)value):value.toString();
    }
    private static JSONObject params(JSONObject row)throws JSONException{
        JSONObject value=row.optJSONObject("request");if(value==null||value.length()==0)throw new JSONException("Missing request");return value;
    }
    static JSONObject nextRequest(JSONObject current,JSONObject supplied,int contentRows)throws SourceException{
        try{
            if(contentRows<=0)throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
            JSONObject next=new JSONObject(current.toString());Iterator<String> keys=supplied.keys();
            while(keys.hasNext()){
                String key=keys.next();
                if(key.equals("key")||key.equals("app"))throw invalid();
                boolean paging=key.equals("offset")||key.equals("limit")||key.equals("page")||key.equals("cursor");
                if(!paging&&current.has(key)&&!Objects.equals(current.get(key).toString(),supplied.get(key).toString()))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                next.put(key,supplied.get(key));
            }
            if(supplied.has("offset")){
                String offset=supplied.get("offset").toString();
                if(!offset.matches("[0-9]{1,9}")||Long.parseLong(offset)<=current.optLong("offset",0))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
            }else if(!supplied.has("cursor")&&!supplied.has("page"))next.put("offset",current.optLong("offset",0)+contentRows);
            if(supplied.has("page")){
                String page=supplied.get("page").toString();
                if(!page.matches("[0-9]{1,9}")||Long.parseLong(page)<=current.optLong("page",0))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
            }
            if(supplied.has("cursor")&&(supplied.optString("cursor").isEmpty()||supplied.optString("cursor").equals(current.optString("cursor"))))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
            return next;
        }catch(JSONException ex){throw invalid();}
    }
    private static String identity(JSONObject row,String container)throws JSONException{
        String id=row.optString("id",row.optString("fid",""));if(!id.isEmpty())return ChannelIdentity.digest(container+"/id:"+id);
        JSONObject req=row.optJSONObject("request");return ChannelIdentity.digest(container+"/"+(req==null?row.getString("title"):canonical(req)));
    }
    private static String url(String value)throws SourceException{
        HttpUrl u=HttpUrl.parse(value);if(u==null||!u.username().isEmpty()||!u.password().isEmpty())throw invalid();return u.toString();
    }
    public static final class Section {
        public final String id,name;
        private final String request;
        Section(String id,String name,String request){this.id=id;this.name=name;this.request=request;}
        @Override public String toString(){return "VPortalSection";}
    }
    public List<Section> sections()throws SourceException{
        try{
            JSONObject root=request(new JSONObject());
            if(!"videoportal".equals(root.optString("type"))||root.optBoolean("truncated"))throw invalid();
            JSONArray items=root.getJSONArray("items");if(items.length()>10000)throw new SourceException(SourceException.Kind.TOO_LARGE);
            List<Section> out=new ArrayList<>();Set<String> ids=new HashSet<>();
            for(int i=0;i<items.length();i++){
                JSONObject row=items.getJSONObject(i);String type=row.getString("type");
                // Direct root titles and root pagination are handled by the full catalogue scan,
                // not by the section picker. They must not make valid category discovery fail.
                if(type.equals("search")||type.equals("filter")||type.equals("stream")||type.equals("multistream")||type.equals("next"))continue;
                if(!type.equals("category"))throw new SourceException(SourceException.Kind.UNSUPPORTED_FORMAT);
                String id=identity(row,""),name=row.getString("title");if(name.trim().isEmpty()||!ids.add(id))throw invalid();
                out.add(new Section(id,name,params(row).toString()));
            }
            return Collections.unmodifiableList(out);
        }catch(JSONException ex){throw invalid();}
    }
    public Catalogue section(Section section)throws SourceException{
        try{return scan(new JSONObject(section.request),null,section.id,section.name);}catch(JSONException ex){throw invalid();}
    }
    public static final class Catalogue {
        public final List<MediaEntry> movies=new ArrayList<>(),series=new ArrayList<>(),episodes=new ArrayList<>();
        public final List<ProviderCategory> categories=new ArrayList<>();
    }
    private static final class Task {
        final JSONObject request;final String category,path;final int depth,season;final Map<String,String> metadata;
        Task(JSONObject request,String category,String path,int depth){this(request,category,path,depth,0);}
        Task(JSONObject request,String category,String path,int depth,int season){this(request,category,path,depth,season,Collections.emptyMap());}
        Task(JSONObject request,String category,String path,int depth,int season,Map<String,String> metadata){this.metadata=metadata;this.season=season;this.request=request;this.category=category;this.path=path;this.depth=depth;}
    }
    /** Validate access cheaply; registration must not enumerate the whole media library. */
    public void validateAccess()throws SourceException{
        JSONObject root=request(new JSONObject());
        if(!"videoportal".equals(root.optString("type"))||root.optJSONArray("items")==null||root.optBoolean("truncated"))throw invalid();
    }
    public Catalogue catalogue()throws SourceException{return scan(new JSONObject(),null);}
    public Catalogue episodes(String request,String parent)throws SourceException{
        try{return scan(new JSONObject(request),parent);}catch(JSONException ex){throw invalid();}
    }
    public SectionCursor searchCursor(String query)throws SourceException{
        if(query==null||query.trim().isEmpty()||query.length()>200)throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        try{return new SectionCursor(new JSONObject().put("cmd","search").put("query",query.trim()),null,"","");}catch(JSONException ex){throw invalid();}
    }
    private static Map<String,String> metadata(JSONObject row,Map<String,String> parent){
        Map<String,String> out=new LinkedHashMap<>(parent);out.remove("provider_id");
        for(String key:new String[]{"year","duration","agelimit","country","genre","rating","director","actors","fhd","4k","hdr"}){
            Object value=row.opt(key);if(value==null||value==JSONObject.NULL)continue;
            if(value instanceof String||value instanceof Number||value instanceof Boolean){String text=value.toString().trim();if(!text.isEmpty())out.put(key,text.substring(0,Math.min(text.length(),1000)));}
        }
        out.putAll(VodAge.inherit(parent,VodAge.fields(row)));
        String fid=row.optString("fid",row.optString("id",""));if(!fid.isEmpty())out.put("provider_id",fid);
        return out;
    }
    public SectionCursor episodeCursor(String request,String parent)throws SourceException{
        if(parent==null||parent.trim().isEmpty())throw new SourceException(SourceException.Kind.INVALID_SOURCE);
        try{return new SectionCursor(new JSONObject(request),parent,"","");}catch(JSONException ex){throw invalid();}
    }
    private Catalogue scan(JSONObject initial,String parent)throws SourceException{return scan(initial,parent,"","");}
    public SectionCursor sectionCursor(Section section)throws SourceException{
        try{return new SectionCursor(new JSONObject(section.request),null,section.id,section.name);}catch(JSONException ex){throw invalid();}
    }
    private Catalogue scan(JSONObject initial,String parent,String rootCategory,String rootPath)throws SourceException{
        SectionCursor cursor=new SectionCursor(initial,parent,rootCategory,rootPath);Catalogue all=new Catalogue();
        while(cursor.hasMore()){Catalogue batch=cursor.next();all.movies.addAll(batch.movies);all.series.addAll(batch.series);all.episodes.addAll(batch.episodes);all.categories.addAll(batch.categories);}
        return all;
    }
    private void normalizePageLimit(JSONObject request)throws JSONException,SourceException{
        if(!request.has("limit")||request.isNull("limit")){request.put("limit",PAGE_LIMIT);return;}
        String value=request.get("limit").toString();
        if(!value.matches("-?[0-9]{1,18}")){diagnostic(true,tag()+" stage=page_limit result=INVALID_RESPONSE");throw invalid();}
        long n=Long.parseLong(value);
        if(n< -1){diagnostic(true,tag()+" stage=page_limit result=INVALID_RESPONSE");throw invalid();}
        if(n<=0||n>PAGE_LIMIT){
            diagnostic(false,tag()+" stage=page_limit normalized="+PAGE_LIMIT+" reason="+(n<=0?"unspecified":"above_cap"));
            request.put("limit",PAGE_LIMIT);
        }
    }
    public final class SectionCursor {
        private final Deque<Task> queue=new ArrayDeque<>();
        private final Set<String> visited=new HashSet<>(),identities=new HashSet<>();
        private final Map<Integer,Integer> sequence=new HashMap<>();
        private final String parent,rootCategory,rootPath;
        private boolean first=true;
        private int received;
        private SectionCursor(JSONObject initial,String parent,String category,String path){this.parent=parent;rootCategory=category;rootPath=path;queue.add(new Task(initial,category,path,0));}
        public boolean hasMore(){return !queue.isEmpty();}
        public Catalogue next()throws SourceException{
            Catalogue out=new Catalogue();if(first&&!rootCategory.isEmpty())out.categories.add(new ProviderCategory(rootCategory,rootPath,""));first=false;
            try{
                if(!queue.isEmpty()){
                interrupted();Task task=queue.removeFirst();if(task.depth>32){diagnostic(true,tag()+" stage=budget limit=depth");throw new SourceException(SourceException.Kind.TOO_LARGE);}
                // A provider can advertise a large page size or zero (= unspecified/all).
                // Bound the outgoing request rather than rejecting the entire section.
                // Smaller positive limits stay unchanged, as do route and cursor fields.
                normalizePageLimit(task.request);
                if(!visited.add(canonical(task.request)))throw new SourceException(SourceException.Kind.INCOMPLETE_CATALOGUE);
                JSONObject data=request(task.request);String type=data.optString("type");
                if(!(type.equals("videoportal")||type.equals("category")||type.equals("multistream"))||data.optBoolean("truncated"))throw invalid();
                int pageSeason=VodEpisodeMetadata.season(data.optInt("season",data.optInt("season_number",-1)),data.optString("title",""),task.season);
                Map<String,String> pageMetadata=metadata(data,task.metadata);
                JSONArray items=data.getJSONArray("items");rows+=items.length();if(rows>MAX_ROWS){diagnostic(true,tag()+" stage=budget limit=rows count="+rows);throw new SourceException(SourceException.Kind.TOO_LARGE);}
                boolean next=false;
                for(int i=0;i<items.length();i++){
                    JSONObject item=items.getJSONObject(i);String kind=item.getString("type");
                    if(kind.equals("next")){
                        if(next)throw invalid();next=true;
                        int count=0;for(int n=0;n<items.length();n++){String t=items.getJSONObject(n).optString("type");if(!t.equals("next")&&!t.equals("search")&&!t.equals("filter"))count++;}
                        JSONObject page=nextRequest(task.request,params(item),count);
                        queue.addFirst(new Task(page,task.category,task.path,task.depth,pageSeason,pageMetadata));continue;
                    }
                    if(kind.equals("search")||kind.equals("filter"))continue;
                    String title=item.getString("title");if(title.trim().isEmpty())throw invalid();
                    String id=identity(item,task.category),poster=item.optString("img",item.optString("imglr",item.optString("image",item.optString("poster",item.optString("icon",data.optString("img",data.optString("imglr",""))))))),plot=item.optString("description",data.optString("description",""));
                    if(kind.equals("category")){
                        String path=task.path.isEmpty()?title:task.path+" / "+title;
                        if(parent==null){out.categories.add(new ProviderCategory(id,path,task.category));if(out.categories.size()>10000)throw new SourceException(SourceException.Kind.TOO_LARGE);}
                        queue.addLast(new Task(params(item),id,path,task.depth+1,VodEpisodeMetadata.season(item.optInt("season",item.optInt("season_number",-1)),title,pageSeason),metadata(item,pageMetadata)));
                    }else if(kind.equals("multistream")&&parent==null){
                        if(!identities.add("series:"+id))throw invalid();
                        out.series.add(new MediaEntry(MediaEntry.Kind.SERIES,id,title,task.category,poster,plot,"","","",0,0,params(item).toString(),Collections.emptyMap(),metadata(item,pageMetadata)));
                    }else if(kind.equals("multistream"))queue.addLast(new Task(params(item),task.category,task.path,task.depth+1,VodEpisodeMetadata.season(item.optInt("season",item.optInt("season_number",-1)),title,pageSeason),metadata(item,pageMetadata)));
                    else if(kind.equals("stream")){
                        if(!identities.add("stream:"+id))throw invalid();
                        JSONObject locator=new JSONObject();
                        if(item.optJSONObject("request")!=null)locator.put("request",params(item));
                        else {url(item.getString("url"));locator.put("container",task.request);locator.put("identity",id);locator.put("category",task.category);}
                        int season=parent==null?0:VodEpisodeMetadata.season(item.optInt("season",item.optInt("season_number",-1)),title,pageSeason);
                        int episode=parent==null?0:VodEpisodeMetadata.episode(item.optInt("episode",item.optInt("episode_number",-1)),title,sequence.getOrDefault(season,0)+1);
                        sequence.put(season,Math.max(sequence.getOrDefault(season,0),episode));
                        MediaEntry e=new MediaEntry(parent==null?MediaEntry.Kind.MOVIE:MediaEntry.Kind.EPISODE,id,title,task.category,poster,plot,"","",parent==null?"":parent,
                            season,episode,locator.toString(),Collections.emptyMap(),metadata(item,pageMetadata));
                        if(parent==null)out.movies.add(e);else out.episodes.add(e);
                    }else throw invalid();
                }
                }
                received+=out.movies.size()+out.series.size()+out.episodes.size();
                CatalogueProgress.publish(CatalogueProgress.Stage.VPORTAL,received,-1);
                return out;
            }catch(JSONException ex){throw invalid();}
        }
    }
    public String resolve(String locator)throws SourceException{return resolve(locator,VodQuality.AUTO);}
    public String resolve(String locator,VodQuality quality)throws SourceException{
        try{
            JSONObject ref=new JSONObject(locator),result;
            if(ref.has("request"))result=request(ref.getJSONObject("request"));
            else {
                JSONObject page=request(ref.getJSONObject("container"));JSONArray items=page.getJSONArray("items");result=null;
                for(int i=0;i<items.length();i++){JSONObject item=items.getJSONObject(i);if("stream".equals(item.optString("type"))&&identity(item,ref.getString("category")).equals(ref.getString("identity"))){if(result!=null)throw invalid();result=item;}}
                if(result==null)throw invalid();
            }
            String link=result.optString("url","");
            if(!link.isEmpty()){try{link=url(link);}catch(SourceException ex){link="";}}
            if(quality==VodQuality.AUTO&&!link.isEmpty())return link;
            JSONObject variants=result.optJSONObject("variants");Map<String,String> usable=new TreeMap<>();
            if(variants!=null){Iterator<String> keys=variants.keys();while(keys.hasNext()){String k=keys.next();try{usable.put(k,url(variants.optString(k)));}catch(SourceException ignored){}}}
            String selected=quality.choose(usable.keySet());if(selected!=null)return usable.get(selected);
            if(!link.isEmpty())return url(link);
            throw invalid();
        }catch(JSONException ex){throw invalid();}
    }
}
