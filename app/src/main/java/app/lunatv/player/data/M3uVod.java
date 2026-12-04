package app.lunatv.player.data;
import app.lunatv.player.model.*;
import java.util.*;
import java.net.URI;
/** Conservative classification: explicit type wins; only finite file extensions are inferred. */
public final class M3uVod {
    private M3uVod(){}
    private static String attr(Channel c,String key){return c.attributes.getOrDefault(key,"").trim();}
    private static int number(Channel c,String key){try{return Integer.parseInt(attr(c,key));}catch(NumberFormatException ex){return -1;}}
    private static String seriesName(Channel c){return attr(c,"series-name");}
    private static boolean episode(Channel c){
        String type=attr(c,"media-type");if(type.isEmpty())type=attr(c,"type");
        type=type.toLowerCase(Locale.ROOT);
        if(!type.isEmpty()&&!type.equals("series")&&!type.equals("episode"))return false;
        return !seriesName(c).isEmpty()&&number(c,"season")>=0&&number(c,"episode")>0;
    }
    private static String seriesId(Channel c){return ChannelIdentity.digest("m3u-series:"+(attr(c,"series-id").isEmpty()?seriesName(c):attr(c,"series-id")));}
    public static List<MediaEntry> series(Playlist playlist){
        Map<String,MediaEntry> out=new LinkedHashMap<>();
        for(Channel c:playlist.channels)if(episode(c)){
            String id=seriesId(c);out.putIfAbsent(id,new MediaEntry(MediaEntry.Kind.SERIES,id,seriesName(c),c.group,c.logo,"","","","",0,0));
        }
        return new ArrayList<>(out.values());
    }
    public static List<MediaEntry> episodes(Playlist playlist,String parent){
        List<MediaEntry> out=new ArrayList<>();
        for(Map.Entry<String,Channel> row:ChannelIdentity.assign(playlist.channels).entrySet()){
            Channel c=row.getValue();if(!episode(c)||!seriesId(c).equals(parent))continue;
            out.add(new MediaEntry(MediaEntry.Kind.EPISODE,row.getKey(),c.name,c.group,c.logo,"","",c.url,parent,number(c,"season"),number(c,"episode"),"",c.headers));
        }
        return out;
    }
    public static boolean movie(Channel c){
        if(episode(c)||!seriesName(c).isEmpty())return false;
        String type=c.attributes.getOrDefault("media-type",c.attributes.getOrDefault("type","")).toLowerCase(Locale.ROOT);
        if(!type.isEmpty())return type.equals("movie")||type.equals("vod");
        String path;try{path=URI.create(c.url).getPath().toLowerCase(Locale.ROOT);}catch(RuntimeException ex){return false;}
        return path.matches(".*\\.(mp4|mkv|avi|mov|webm|m4v)$");
    }
    public static List<MediaEntry> movies(Playlist playlist){
        List<MediaEntry> out=new ArrayList<>();
        for(Map.Entry<String,Channel> row:ChannelIdentity.assign(playlist.channels).entrySet()){
            Channel c=row.getValue();if(!movie(c))continue;
            out.add(new MediaEntry(MediaEntry.Kind.MOVIE,row.getKey(),c.name,c.group,c.logo,"","",c.url,"",0,0,"",c.headers));
        }
        return out;
    }
    public static List<ProviderCategory> categories(List<MediaEntry> entries){
        Map<String,ProviderCategory> out=new LinkedHashMap<>();
        for(MediaEntry e:entries)if(!e.categoryId.isEmpty())out.putIfAbsent(e.categoryId,new ProviderCategory(e.categoryId,e.categoryId,""));
        return new ArrayList<>(out.values());
    }
}
