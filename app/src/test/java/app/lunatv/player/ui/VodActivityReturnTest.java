package app.lunatv.player.ui;
import android.content.Context;
import android.os.*;
import android.view.View;
import android.widget.GridView;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import java.lang.reflect.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class VodActivityReturnTest {
    private ChannelDb db;private ActivityController<VodActivity> screen;private VodActivity activity;
    private static Object get(Object owner,String name)throws Exception{Field field=VodActivity.class.getDeclaredField(name);field.setAccessible(true);return field.get(owner);}
    private static void set(Object owner,String name,Object value)throws Exception{Field field=VodActivity.class.getDeclaredField(name);field.setAccessible(true);field.set(owner,value);}
    private static void resetServices()throws Exception{Field field=AppServices.class.getDeclaredField("instance");field.setAccessible(true);AppServices old=(AppServices)field.get(null);if(old!=null)old.database.close();field.set(null,null);}
    @Before public void setup()throws Exception{resetServices();Context context=RuntimeEnvironment.getApplication();context.deleteDatabase("lunatv.db");context.getSharedPreferences("parental",0).edit().clear().commit();db=VodUiFixtures.open(context);create(null);}
    private void create(Bundle saved)throws Exception{screen=Robolectric.buildActivity(VodActivity.class).create(saved);activity=screen.get();set(activity,"service",new VodService(db));}
    @After public void cleanup()throws Exception{if(screen!=null)screen.pause().stop().destroy();db.close();resetServices();}
    private VodBrowseState state()throws Exception{return (VodBrowseState)get(activity,"state");}
    private void start()throws Exception{screen.start().resume().visible();drain();}
    private void drain()throws Exception{for(int i=0;i<8;i++){((ExecutorService)get(activity,"worker")).submit(()->{}).get(5,TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();layout();if(!(Boolean)get(activity,"busy"))return;}fail("Catalogue never became idle");}
    private void layout(){View decor=activity.getWindow().getDecorView();decor.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));decor.layout(0,0,1920,1080);Shadows.shadowOf(Looper.getMainLooper()).idle();}
    private void choose(int index)throws Exception{GridView grid=(GridView)get(activity,"grid");assertTrue(grid.requestFocus());grid.setSelection(index);layout();layout();assertEquals(index,grid.getSelectedItemPosition());}
    private StoredMedia selected()throws Exception{return (StoredMedia)get(activity,"selected");}
    @Test public void returningToFilteredPageRestoresSameCardWithoutStartingPlayer()throws Exception{state().source("a");state().category("c",null);state().search("Movie");state().filter(VodBrowseState.Filter.FAVORITES);state().page(30);start();choose(5);String id=selected().entry.id;screen.pause().stop();start();assertEquals(id,selected().entry.id);assertEquals(30,state().query().offset);assertEquals("Movie",state().query().search);assertEquals(VodBrowseState.Filter.FAVORITES,state().query().filter);assertTrue(((GridView)get(activity,"grid")).hasFocus());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void recreationRestoresEpisodeAndBackRestoresSeriesQuery()throws Exception{state().source("a");state().kind(MediaEntry.Kind.SERIES);state().category("c",null);state().search("Show");state().filter(VodBrowseState.Filter.FAVORITES);state().enter(db.vod().item("a",MediaEntry.Kind.SERIES,"","show"));state().category(null,2);state().search("Episode");state().page(30);start();choose(6);String id=selected().entry.id;Bundle saved=new Bundle();Method save=VodActivity.class.getDeclaredMethod("onSaveInstanceState",Bundle.class);save.setAccessible(true);save.invoke(activity,saved);screen.pause().stop().destroy();screen=null;create(saved);start();assertEquals(id,selected().entry.id);assertEquals(Integer.valueOf(2),state().query().season);assertEquals(30,state().query().offset);activity.onBackPressed();drain();assertEquals(MediaEntry.Kind.SERIES,state().query().kind);assertEquals("Show",state().query().search);assertEquals(VodBrowseState.Filter.FAVORITES,state().query().filter);assertEquals("show",selected().entry.id);assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void disabledSourceFallsBackWithoutReusingOtherSourceBookmark()throws Exception{state().source("a");start();choose(5);screen.pause().stop();db.setSourceEnabled("a",false);start();assertEquals("b",state().query().source);assertEquals("b",selected().sourceId);assertEquals("m0",selected().entry.id);assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void removedCardFallsBackToAvailableRowAndEmptyRegistryStaysIdle()throws Exception{state().source("a");start();choose(5);String removed=selected().entry.id;screen.pause().stop();VodUiFixtures.movies(db,"a",removed);start();assertEquals("m0",selected().entry.id);screen.pause().stop();db.setSourceEnabled("a",false);db.setSourceEnabled("b",false);start();assertNull(selected());assertNull(state().query().source);assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
}
