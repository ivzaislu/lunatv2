package app.lunatv.player.ui;
import android.content.Context;
import android.app.AlertDialog;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.EditText;
import app.lunatv.player.R;
import org.robolectric.shadows.ShadowAlertDialog;
import okhttp3.mockwebserver.*;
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
    @Test public void movieLaunchConsumesRepeatedOpenBeforeStopAndRestoresSelection()throws Exception{
        state().source("a");start();choose(5);String id=selected().entry.id;
        click("open");android.content.Intent intent=Shadows.shadowOf(activity).getNextStartedActivity();
        assertNotNull(intent);assertEquals(VodPlayerActivity.class.getName(),intent.getComponent().getClassName());
        assertEquals(id,intent.getStringExtra("id"));assertFalse((Boolean)get(activity,"started"));
        click("open");click("series");activity.onBackPressed();
        assertNull(Shadows.shadowOf(activity).getNextStartedActivity());assertFalse(activity.isFinishing());assertEquals(MediaEntry.Kind.MOVIE,state().query().kind);
        screen.pause().stop();click("open");assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
        start();assertEquals(id,selected().entry.id);assertTrue(control("grid").hasFocus());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
        click("open");android.content.Intent reopened=Shadows.shadowOf(activity).getNextStartedActivity();assertNotNull(reopened);assertEquals(id,reopened.getStringExtra("id"));
    }
    @Test public void episodeLaunchIgnoresLateGridAndBackUntilCatalogueReturns()throws Exception{
        state().source("a");state().kind(MediaEntry.Kind.SERIES);state().enter(db.vod().item("a",MediaEntry.Kind.SERIES,"","show"));
        start();choose(5);String id=selected().entry.id;GridView grid=(GridView)get(activity,"grid");
        click("open");android.content.Intent intent=Shadows.shadowOf(activity).getNextStartedActivity();assertNotNull(intent);
        assertEquals("show",intent.getStringExtra("parent"));assertEquals(id,intent.getStringExtra("id"));
        grid.getOnItemClickListener().onItemClick(grid,null,0,0);click("open");activity.onBackPressed();
        assertNull(Shadows.shadowOf(activity).getNextStartedActivity());assertEquals(id,state().focusedId());assertEquals(MediaEntry.Kind.EPISODE,state().query().kind);
        screen.pause().stop();start();assertEquals(id,selected().entry.id);assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
        activity.onBackPressed();drain();assertEquals(MediaEntry.Kind.SERIES,state().query().kind);assertEquals("show",selected().entry.id);
    }
    @Test public void disabledSourceFallsBackWithoutReusingOtherSourceBookmark()throws Exception{state().source("a");start();choose(5);screen.pause().stop();db.setSourceEnabled("a",false);start();assertEquals("b",state().query().source);assertEquals("b",selected().sourceId);assertEquals("m0",selected().entry.id);assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void removedCardFallsBackToAvailableRowAndEmptyRegistryStaysIdle()throws Exception{state().source("a");start();choose(5);String removed=selected().entry.id;screen.pause().stop();VodUiFixtures.movies(db,"a",removed);start();assertEquals("m0",selected().entry.id);screen.pause().stop();db.setSourceEnabled("a",false);db.setSourceEnabled("b",false);start();assertNull(selected());assertNull(state().query().source);assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    private View control(String name)throws Exception{return (View)get(activity,name);}
    private void ok()throws Exception{
        layout();AlertDialog before=ShadowAlertDialog.getLatestAlertDialog();
        assertTrue("Initial OK down reaches focused button",activity.dispatchKeyEvent(new KeyEvent(1,2,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,0)));
        // Native buttons may leave repeated down unconsumed; action must still wait for release.
        activity.dispatchKeyEvent(new KeyEvent(1,3,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,1));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse("Held OK must not start a load",(Boolean)get(activity,"busy"));
        assertFalse("Held OK must not leave the catalogue",activity.isFinishing());
        assertSame("Held OK must not open a dialog",before,ShadowAlertDialog.getLatestAlertDialog());
        assertTrue("OK release activates the focused button",activity.dispatchKeyEvent(new KeyEvent(1,4,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_CENTER,0)));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
    private void click(String name)throws Exception{control(name).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();}
    @Test public void registryReadFailureOffersFocusedRetryAndRecoversWithRemoteOk()throws Exception{db.getWritableDatabase().execSQL("ALTER TABLE sources RENAME TO sources_temporarily_unavailable");start();assertTrue(control("retry").hasFocus());assertEquals(View.VISIBLE,control("retry").getVisibility());assertFalse(control("open").isEnabled());assertFalse(control("source").isEnabled());db.getWritableDatabase().execSQL("ALTER TABLE sources_temporarily_unavailable RENAME TO sources");ok();drain();assertNotNull(selected());assertEquals(View.GONE,control("retry").getVisibility());assertTrue(control("grid").hasFocus());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void emptySearchFocusesSearchAndRemoteOkOpensEditor()throws Exception{state().source("a");state().search("not-in-catalogue");start();assertNull(selected());assertTrue(control("search").hasFocus());assertFalse(control("open").isEnabled());assertFalse(control("parentalButton").isEnabled());ok();assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void emptyFiltersAndCategoriesKeepTheirRecoveryActionsFocused()throws Exception{for(StoredMedia row:db.vod().list("a",MediaEntry.Kind.MOVIE,"",null,"",false,false,100,0))db.vod().setFavorite("a",MediaEntry.Kind.MOVIE,"",row.entry.id,false);state().source("a");state().filter(VodBrowseState.Filter.FAVORITES);start();assertNull(selected());assertTrue(control("filter").hasFocus());screen.pause().stop();state().filter(VodBrowseState.Filter.ALL);state().category("missing-category",null);start();assertNull(selected());assertTrue(control("category").hasFocus());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void clearingEmptySearchOffersRefreshWithoutAutomaticNetworkOrPlayer()throws Exception{db.getWritableDatabase().delete("vod_items","source=? AND kind=?",new String[]{"a","MOVIE"});state().source("a");state().search("missing");start();click("search");ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick();drain();assertEquals("",state().query().search);assertNull(selected());assertTrue(control("refresh").hasFocus());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void noSourcesFocusesLiveReturnAndRemoteOkExitsCatalogue()throws Exception{db.setSourceEnabled("a",false);db.setSourceEnabled("b",false);start();assertNull(selected());assertTrue(control("live").hasFocus());assertFalse(control("retry").getVisibility()==View.VISIBLE);ok();assertTrue(activity.isFinishing());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}
    @Test public void stoppingClosesSearchAndLateConfirmationCannotChangeQuery()throws Exception{state().source("a");state().search("Movie");start();click("search");AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();assertTrue(dialog.isShowing());screen.pause().stop();assertFalse(dialog.isShowing());dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("Movie",state().query().search);assertFalse((Boolean)get(activity,"busy"));assertNull(Shadows.shadowOf(activity).getNextStartedActivity());screen.start().resume().visible();drain();dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("Movie",state().query().search);assertFalse((Boolean)get(activity,"busy"));}
    @Test public void failedPortalReturnPreservesPageAndBookmarkForRetry()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();db.register(VPortalLink.parse("portal::[key:synthetic]"+server.url("/api/v1/")).configuration("v","Portal"));
            String sections="{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Films\",\"request\":{\"cmd\":\"flicks\",\"fid\":1}}]}";
            server.enqueue(new MockResponse().setHeader("Content-Type","application/json").setBody(sections));
            VodUiFixtures.movies(db,"v",null);state().source("v");state().page(30);start();choose(5);String id=selected().entry.id;
            screen.pause().stop();db.getWritableDatabase().delete("vod_items","source=? AND kind=?",new String[]{"v","MOVIE"});
            server.enqueue(new MockResponse().setResponseCode(503));
            server.enqueue(new MockResponse().setHeader("Content-Type","application/json").setBody(sections));
            start();assertNull(selected());assertEquals(30,state().query().offset);assertEquals(id,state().focusedId());
            assertEquals(2,server.getRequestCount());assertTrue(control("retry").hasFocus());assertFalse(control("open").isEnabled());
            VodUiFixtures.movies(db,"v",null);click("retry");drain();
            assertEquals(3,server.getRequestCount());assertEquals(30,state().query().offset);assertEquals(id,selected().entry.id);
            assertEquals(View.GONE,control("retry").getVisibility());assertTrue(control("grid").hasFocus());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
        }
    }
    @Test public void confirmedEmptyPageStillFallsBackToPreviousAvailablePage()throws Exception{
        state().source("a");state().page(60);start();assertEquals(30,state().query().offset);assertNotNull(selected());
        assertEquals(View.GONE,control("retry").getVisibility());assertTrue(control("grid").hasFocus());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
    }
    @Test public void portalRootRefreshActuallyImportsBothKindsAndKeepsCacheOnFailure()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.start();db.register(VPortalLink.parse("portal::[key:synthetic]"+server.url("/api/v1/")).configuration("v","Portal"));
            String root="{\"type\":\"videoportal\",\"items\":[{\"type\":\"category\",\"title\":\"Library\",\"request\":{\"cmd\":\"list\",\"limit\":1000}}]}";
            server.enqueue(new MockResponse().setBody(root));state().source("v");start();assertNull(selected());assertEquals(1,server.getRequestCount());
            server.enqueue(new MockResponse().setBody(root));server.enqueue(new MockResponse().setBody("{\"type\":\"category\",\"items\":[{\"type\":\"stream\",\"fid\":1,\"title\":\"Film\",\"request\":{\"cmd\":\"play\",\"fid\":1}},{\"type\":\"multistream\",\"fid\":2,\"title\":\"Show\",\"request\":{\"cmd\":\"show\",\"fid\":2}}]}"));server.enqueue(new MockResponse().setBody(root));
            click("refresh");drain();assertNotNull(selected());assertEquals("Film",selected().entry.name);assertEquals(1,db.vod().list("v",MediaEntry.Kind.SERIES,"",null,"",false,false,10,0).size());assertEquals(4,server.getRequestCount());
            server.enqueue(new MockResponse().setResponseCode(503));server.enqueue(new MockResponse().setBody(root));click("refresh");drain();assertEquals("Film",selected().entry.name);assertEquals(View.VISIBLE,control("retry").getVisibility());assertEquals(6,server.getRequestCount());
        }
    }
    @Test public void portalFailureKeepsCachedCardsAndExposesRetry()throws Exception{try(MockWebServer server=new MockWebServer()){server.start();db.register(VPortalLink.parse("portal::[key:synthetic]"+server.url("/api/v1/")).configuration("v","Portal"));VodUiFixtures.movies(db,"v",null);server.enqueue(new MockResponse().setResponseCode(503));state().source("v");start();assertNotNull(selected());assertEquals("v",selected().sourceId);assertEquals(View.VISIBLE,control("retry").getVisibility());assertTrue(control("grid").hasFocus());assertTrue(control("open").isEnabled());assertEquals(activity.getString(R.string.vod_cached_error),((android.widget.TextView)control("status")).getText().toString());assertNull(Shadows.shadowOf(activity).getNextStartedActivity());}}
}
