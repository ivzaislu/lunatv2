package app.lunatv.player.data;
import android.content.Context;
import app.lunatv.player.model.*;
import java.util.*;
public final class VodUiFixtures {
    private VodUiFixtures(){}
    public static ChannelDb open(Context context){context.deleteDatabase("vod-ui-test.db");ChannelDb db=new ChannelDb(context,"vod-ui-test.db",SecretCipherTest.testCipher());for(String source:Arrays.asList("a","b")){db.register(new IptvSource(source,IptvSource.Type.M3U,source,"https://invalid.example/list",Collections.emptyMap()));movies(db,source,null);}MediaEntry show=new MediaEntry(MediaEntry.Kind.SERIES,"show","Show","c","","","","","",0,0);db.vod().replaceCatalogue("a",MediaEntry.Kind.SERIES,Collections.singletonList(new ProviderCategory("c","Category","")),Collections.singletonList(show));db.vod().setFavorite("a",MediaEntry.Kind.SERIES,"","show",true);List<MediaEntry> episodes=new ArrayList<>();for(int i=0;i<40;i++)episodes.add(new MediaEntry(MediaEntry.Kind.EPISODE,"e"+i,"Episode "+i,"","","","mp4","https://invalid.example/e"+i,"show",2,i+1));db.vod().replaceEpisodes("a","show",episodes);return db;}
    public static void movies(ChannelDb db,String source,String omit){List<MediaEntry> movies=new ArrayList<>();for(int i=0;i<40;i++)if(!("m"+i).equals(omit))movies.add(new MediaEntry(MediaEntry.Kind.MOVIE,"m"+i,"Movie "+i,"c","","","mp4","https://invalid.example/m"+i,"",0,0));db.vod().replaceCatalogue(source,MediaEntry.Kind.MOVIE,Collections.singletonList(new ProviderCategory("c","Category","")),movies);for(MediaEntry movie:movies)db.vod().setFavorite(source,MediaEntry.Kind.MOVIE,"",movie.id,true);}
}
