package app.lunatv.player.data;
import app.lunatv.player.model.*;
import java.util.*;
import java.net.URI;
/** Conservative classification: explicit type wins; only finite file extensions are inferred. */
public final class M3uVod {
    private M3uVod(){}
    public static boolean movie(Channel c){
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
