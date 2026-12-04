package app.lunatv.player.data;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.lunatv.player.model.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class VodStoreTest {
    private static final String NAME="vod-test.db";
    private Context context;private ChannelDb db;private VodStore vod;
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);
        db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());vod=db.vod();
        register("a");register("b");
    }
    @After public void cleanup(){db.close();context.deleteDatabase(NAME);}
    private void register(String id){db.register(new IptvSource(id,IptvSource.Type.XTREAM,id,"https://example.test",Collections.emptyMap()));}
    private static MediaEntry movie(String id,String name,String url){return new MediaEntry(MediaEntry.Kind.MOVIE,id,name,"c","https://example.test/poster-secret","Plot","mp4",url,"",0,0);}
    private static MediaEntry series(String id){return new MediaEntry(MediaEntry.Kind.SERIES,id,"Series "+id,"c","","","","","",0,0);}
    private static MediaEntry episode(String id,String parent,int season,int number){return new MediaEntry(MediaEntry.Kind.EPISODE,id,"Episode "+id,"","","","mp4","https://example.test/"+id,parent,season,number);}
    private static List<ProviderCategory> cats(){return Collections.singletonList(new ProviderCategory("c","Category",""));}
    private void movies(String src,MediaEntry... e){vod.replaceCatalogue(src,MediaEntry.Kind.MOVIE,cats(),Arrays.asList(e));}
    private List<StoredMedia> movies(String src,boolean favorites,boolean history){return vod.list(src,MediaEntry.Kind.MOVIE,"",null,null,favorites,history,100,0);}
    private static MediaEntry sectionFilm(String id,String category){return new MediaEntry(MediaEntry.Kind.MOVIE,id,id,category,"","","mp4","https://example.test/"+id,"",0,0);}
    @Test public void completedSweepRemovesOnlyUnchangedMissingRecords()throws Exception{
        SourceConfiguration config=db.configuration("a");
        List<ProviderCategory> cats=Collections.singletonList(new ProviderCategory("one","One",""));
        vod.replaceSectionVerified(config,MediaEntry.Kind.MOVIE,"one",cats,Arrays.asList(sectionFilm("missing","one"),sectionFilm("updated","one"),sectionFilm("kept","one")));
        vod.replaceSectionVerified(config,MediaEntry.Kind.MOVIE,"two",Collections.singletonList(new ProviderCategory("two","Two","")),Collections.singletonList(sectionFilm("other","two")));
        vod.saveProgress("a",MediaEntry.Kind.MOVIE,"","missing",50,100,false,123);
        VodStore.Snapshot snapshot=vod.snapshot(config,MediaEntry.Kind.MOVIE,"one",null);
        vod.mergeSectionVerified(config,MediaEntry.Kind.MOVIE,"one",cats,Arrays.asList(sectionFilm("updated","one"),sectionFilm("new","one")),true);
        assertEquals(1,vod.finishVerified(snapshot,Collections.singleton("kept")));
        assertNull(vod.item("a",MediaEntry.Kind.MOVIE,"","missing"));assertNotNull(vod.item("a",MediaEntry.Kind.MOVIE,"","updated"));
        assertNotNull(vod.item("a",MediaEntry.Kind.MOVIE,"","new"));assertNotNull(vod.item("a",MediaEntry.Kind.MOVIE,"","other"));
        vod.mergeSectionVerified(config,MediaEntry.Kind.MOVIE,"one",cats,Collections.singletonList(sectionFilm("missing","one")),true);
        assertEquals(50,vod.item("a",MediaEntry.Kind.MOVIE,"","missing").positionMs);
    }
    @Test public void emptySweepPreservesCacheAndDisabledSourceRejectsCleanup()throws Exception{
        SourceConfiguration config=db.configuration("a");List<ProviderCategory> cats=Collections.singletonList(new ProviderCategory("one","One",""));
        vod.replaceSectionVerified(config,MediaEntry.Kind.MOVIE,"one",cats,Arrays.asList(sectionFilm("one","one"),sectionFilm("two","one")));
        VodStore.Snapshot snapshot=vod.snapshot(config,MediaEntry.Kind.MOVIE,"one",null);
        assertEquals(0,vod.finishVerified(snapshot,Collections.emptySet()));assertNotNull(vod.item("a",MediaEntry.Kind.MOVIE,"","one"));
        db.setSourceEnabled("a",false);assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->vod.finishVerified(snapshot,Collections.singleton("two"))).kind);
        db.setSourceEnabled("a",true);assertNotNull(vod.item("a",MediaEntry.Kind.MOVIE,"","one"));
    }
    @Test public void sectionRefreshPreservesOtherSectionsAndProgress()throws Exception{
        SourceConfiguration config=db.configuration("a");
        vod.replaceSectionVerified(config,MediaEntry.Kind.MOVIE,"one",Collections.singletonList(new ProviderCategory("one","One","")),Collections.singletonList(sectionFilm("film1","one")));
        vod.replaceSectionVerified(config,MediaEntry.Kind.MOVIE,"two",Collections.singletonList(new ProviderCategory("two","Two","")),Collections.singletonList(sectionFilm("film2","two")));
        vod.saveProgress("a",MediaEntry.Kind.MOVIE,"","film2",50,100,false,123);
        vod.setFavorite("a",MediaEntry.Kind.MOVIE,"","film2",true);
        vod.replaceSectionVerified(config,MediaEntry.Kind.MOVIE,"one",Collections.singletonList(new ProviderCategory("one","One","")),Collections.singletonList(sectionFilm("film3","one")));
        assertNull(vod.item("a",MediaEntry.Kind.MOVIE,"","film1"));assertNotNull(vod.item("a",MediaEntry.Kind.MOVIE,"","film3"));
        StoredMedia other=vod.item("a",MediaEntry.Kind.MOVIE,"","film2");assertTrue(other.favorite);assertEquals(50,other.positionMs);assertEquals(2,vod.categories("a",MediaEntry.Kind.MOVIE).size());
        db.setSourceEnabled("a",false);
        assertEquals(SourceException.Kind.CANCELLED,assertThrows(SourceException.class,()->vod.replaceSectionVerified(config,MediaEntry.Kind.MOVIE,"one",Collections.singletonList(new ProviderCategory("one","One","")),Collections.singletonList(sectionFilm("stale","one")))).kind);
    }
    @Test public void nextEpisodeCrossesSeasonsAndNeverCrossesSeries()throws Exception{
        vod.replaceCatalogue("a",MediaEntry.Kind.SERIES,cats(),Arrays.asList(series("s1"),series("s2")));
        vod.replaceEpisodes("a","s1",Arrays.asList(episode("e3","s1",2,1),episode("e2","s1",1,2),episode("e1","s1",1,1)));
        vod.replaceEpisodes("a","s2",Collections.singletonList(episode("other","s2",3,1)));
        VodService service=new VodService(db);
        StoredMedia first=service.playable("a",MediaEntry.Kind.EPISODE,"s1","e1");
        StoredMedia second=service.nextEpisode(first);
        assertEquals("e2",second.entry.id);
        StoredMedia third=service.nextEpisode(second);
        assertEquals("e3",third.entry.id);
        assertNull(service.nextEpisode(third));
        db.setSourceEnabled("a",false);
        assertThrows(SourceException.class,()->service.nextEpisode(first));
    }
    @Test public void refreshKeepsFavoriteAndProgress(){
        movies("a",movie("1","Old","https://example.test/old"));
        vod.setFavorite("a",MediaEntry.Kind.MOVIE,"","1",true);
        vod.saveProgress("a",MediaEntry.Kind.MOVIE,"","1",1200,9000,false,10);
        movies("a",movie("2","Other","https://example.test/2"));
        movies("a",movie("1","New","https://example.test/new"));
        StoredMedia m=movies("a",true,true).get(0);
        assertEquals("New",m.entry.name);assertEquals("https://example.test/new",m.entry.url);
        assertEquals(1200,m.positionMs);assertEquals(9000,m.durationMs);assertTrue(m.favorite);
    }
    @Test public void sourceIsolationDisableAndCascade(){
        movies("a",movie("1","A","https://example.test/a"));movies("b",movie("1","B","https://example.test/b"));
        vod.setFavorite("a",MediaEntry.Kind.MOVIE,"","1",true);
        assertEquals(1,movies(null,true,false).size());db.setSourceEnabled("a",false);
        assertEquals("B",movies(null,false,false).get(0).entry.name);assertTrue(movies("a",false,false).isEmpty());
        db.deleteSource("a");assertEquals(1,movies(null,false,false).size());
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM vod_preferences WHERE source='a'",null)){assertTrue(c.moveToFirst());assertEquals(0,c.getInt(0));}
    }
    @Test public void episodeReplacementIsSeriesScopedAndSorted(){
        vod.replaceCatalogue("a",MediaEntry.Kind.SERIES,cats(),Arrays.asList(series("s1"),series("s2")));
        vod.replaceEpisodes("a","s1",Arrays.asList(episode("e2","s1",2,1),episode("e1","s1",1,2)));
        vod.replaceEpisodes("a","s2",Collections.singletonList(episode("e1","s2",1,1)));
        assertEquals("e1",vod.list("a",MediaEntry.Kind.EPISODE,"s1",null,null,false,false,20,0).get(0).entry.id);
        vod.saveProgress("a",MediaEntry.Kind.EPISODE,"s2","e1",20,100,false,100);
        vod.replaceEpisodes("a","s1",Collections.singletonList(episode("e3","s1",1,1)));
        assertEquals(20,vod.list("a",MediaEntry.Kind.EPISODE,"s2",null,null,false,true,20,0).get(0).positionMs);
        vod.replaceCatalogue("a",MediaEntry.Kind.SERIES,cats(),Collections.singletonList(series("s2")));
        assertTrue(vod.list("a",MediaEntry.Kind.EPISODE,"s1",null,null,false,false,20,0).isEmpty());
    }
    @Test public void failedUpdatePreservesCatalogueAndCategories(){
        movies("a",movie("1","A","https://example.test/a"));
        List<ProviderCategory> invalid=Arrays.asList(new ProviderCategory("x","New",""),new ProviderCategory("x","Duplicate",""));
        assertThrows(IllegalArgumentException.class,()->vod.replaceCatalogue("a",MediaEntry.Kind.MOVIE,invalid,Collections.singletonList(movie("2","B","https://example.test/b"))));
        assertEquals("A",movies("a",false,false).get(0).entry.name);assertEquals("Category",vod.categories("a",MediaEntry.Kind.MOVIE).get(0).name);
        assertThrows(IllegalArgumentException.class,()->vod.replaceCatalogue("a",MediaEntry.Kind.MOVIE,cats(),Collections.emptyList()));
        assertEquals(1,movies("a",false,false).size());
    }
    @Test public void encryptedPayloadAndLiteralPrefixSearch(){
        movies("a",movie("1","Фильм 100%","https://example.test/stream-secret"),movie("2","Фильм 100X","https://example.test/2"));
        assertEquals("1",vod.list("a",MediaEntry.Kind.MOVIE,"","c","ФИЛЬМ 100%",false,false,10,0).get(0).entry.id);
        assertEquals(1,vod.list("a",MediaEntry.Kind.MOVIE,"",null,"ФИЛЬМ 100%",false,false,10,0).size());
        assertEquals("2",vod.list("a",MediaEntry.Kind.MOVIE,"",null,null,false,false,1,1).get(0).entry.id);
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT payload FROM vod_items WHERE source='a' AND media_id='1'",null)){
            assertTrue(c.moveToFirst());String bytes=new String(c.getBlob(0),java.nio.charset.StandardCharsets.UTF_8);
            assertFalse(bytes.contains("stream-secret"));assertFalse(bytes.contains("poster-secret"));
        }
    }
    @Test public void migrationFromV4PreservesLiveAndConfiguration(){
        Channel live=new Channel("Live","https://example.test/live","News","epg","");
        IptvSource src=db.configuration("a").source;
        db.replace(src,new Playlist(Collections.singletonList(live),Collections.emptyList(),Collections.emptyMap()));
        SQLiteDatabase old=db.getWritableDatabase();
        old.execSQL("DROP TABLE epg_bindings");old.execSQL("DROP TABLE epg_names");old.execSQL("DROP TABLE epg_programmes");old.execSQL("DROP TABLE epg_channels");old.execSQL("DROP TABLE epg_sources");
        old.execSQL("DROP TABLE vod_preferences");old.execSQL("DROP TABLE vod_items");old.execSQL("DROP TABLE vod_categories");old.setVersion(4);
        db.close();db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());vod=db.vod();
        assertEquals("Live",db.readAll().get(0).name);assertEquals(src.endpoint,db.configuration("a").source.endpoint);
        movies("a",movie("1","New","https://example.test/new"));assertEquals(1,movies("a",false,false).size());
    }
    @Test public void episodePagesFilterSeasonWithoutMixingSeriesOrSources(){
        vod.replaceCatalogue("a",MediaEntry.Kind.SERIES,cats(),Arrays.asList(series("s1"),series("s2")));
        vod.replaceCatalogue("b",MediaEntry.Kind.SERIES,cats(),Collections.singletonList(series("s1")));
        vod.replaceEpisodes("a","s1",Arrays.asList(episode("e1","s1",1,1),episode("e2","s1",2,1),episode("e3","s1",2,2)));
        vod.replaceEpisodes("a","s2",Collections.singletonList(episode("other","s2",3,1)));
        vod.replaceEpisodes("b","s1",Collections.singletonList(episode("foreign","s1",4,1)));
        assertEquals(Arrays.asList(1,2),vod.seasons("a","s1"));
        assertEquals("e3",vod.episodes("a","s1",2,null,false,false,1,1).get(0).entry.id);
        assertEquals(3,vod.episodes("a","s1",null,null,false,false,20,0).size());
        db.setSourceEnabled("a",false);assertTrue(vod.seasons("a","s1").isEmpty());
    }

}
