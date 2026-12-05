package app.lunatv.player;
import android.app.Activity;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.Button;
import app.lunatv.player.data.*;
import app.lunatv.player.model.*;
import app.lunatv.player.playback.*;
import app.lunatv.player.ui.VodActivity;
import app.lunatv.player.ui.VodPlayerActivity;
import java.io.ByteArrayInputStream;
import java.lang.reflect.*;
import java.util.List;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class MainPlaybackHandoffTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private ActivityController<MainActivity> screen;private MainActivity activity;private FiniteLoadFixtures fixture;private StoredChannel row;
    private static Object get(Object target,String name)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);}
    private static void set(Object target,String name,Object value)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
    private Object call(String name,Class<?>[] types,Object... args)throws Exception{Method m=MainActivity.class.getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(activity,args);}
    private static void reset()throws Exception{Field f=AppServices.class.getDeclaredField("instance");f.setAccessible(true);AppServices old=(AppServices)f.get(null);if(old!=null)old.database.close();f.set(null,null);}
    private void drain()throws Exception{for(int n=0;n<3;n++){for(String name:new String[]{"io","guideIo","guideReadIo","viewportIo"})((ExecutorService)get(activity,name)).submit(()->{}).get(5,TimeUnit.SECONDS);CountDownLatch ready=new CountDownLatch(1);AppServices.get(activity).parentalAccess.execute(ready::countDown);assertTrue(ready.await(5,TimeUnit.SECONDS));Shadows.shadowOf(Looper.getMainLooper()).idle();}}
    @Before public void setup()throws Exception{reset();Context context=RuntimeEnvironment.getApplication();context.deleteDatabase("lunatv.db");context.getSharedPreferences("live_navigation",0).edit().clear().commit();context.getSharedPreferences("parental",0).edit().putString("record","unreadable-synthetic-record").commit();AppServices.get(context).parental.initialize();fixture=new FiniteLoadFixtures(context,temp.newFolder());screen=Robolectric.buildActivity(MainActivity.class).setup();activity=screen.get();drain();set(activity,"sources",new SourceService(fixture.db));set(activity,"sourceRegistry",fixture.db.sources());call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));row=fixture.db.channels("finite",false,false).get(0);Channel selected=((java.util.Map<String,Channel>)get(activity,"displays")).get(app.lunatv.player.ui.ChannelNavigation.identity(row));call("tune",new Class<?>[]{Channel.class,boolean.class},selected,true);drain();assertEquals(PlaybackController.State.LOCKED,controller().state());}
    @After public void cleanup()throws Exception{if(screen!=null){screen.pause().stop().destroy();for(String name:new String[]{"io","guideIo","guideReadIo","viewportIo"})assertTrue(((ExecutorService)get(activity,name)).awaitTermination(5,TimeUnit.SECONDS));}if(fixture!=null)fixture.close();reset();}
    private PlaybackController controller()throws Exception{return (PlaybackController)get(activity,"playback");}
    private static View find(View view,String label){if(view instanceof Button&&label.contentEquals(((Button)view).getText()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int n=0;n<group.getChildCount();n++){View match=find(group.getChildAt(n),label);if(match!=null)return match;}}return null;}
    private View vod(){View button=find(activity.getWindow().getDecorView(),activity.getString(R.string.vod_title));assertNotNull(button);return button;}
    private void launchArchive()throws Exception{Intent intent=VodPlayerActivity.archiveIntent(activity,row.sourceId,row.key,new EpgProgramme("channel",1000,2000,"Past","","",""));call("openScreenForResult",new Class<?>[]{Intent.class,int.class},intent,204);}
    private void result(int result,Intent data)throws Exception{call("onActivityResult",new Class<?>[]{int.class,int.class,Intent.class},204,result,data);}
    @Test public void vodLaunchStopsLiveBeforeOnStopAndRejectsDuplicateCallback()throws Exception{PlaybackController old=controller();new FinitePlaybackFixtures(old,5000,10000,true);vod().performClick();assertFalse((Boolean)get(activity,"started"));assertNull(controller());assertNull(get(old,"player"));Intent opened=Shadows.shadowOf(activity).getNextStartedActivity();assertNotNull(opened);assertEquals(VodActivity.class.getName(),opened.getComponent().getClassName());vod().performClick();assertNull(Shadows.shadowOf(activity).getNextStartedActivity());assertTrue((Boolean)get(activity,"resumeAutoplay"));screen.pause().stop();screen.start();vod().performClick();assertNull(Shadows.shadowOf(activity).getNextStartedActivity());assertNull(controller());screen.resume().visible();drain();assertNotNull(controller());}
    @Test public void archiveLiveResultUpdatesSelectionButWaitsForOnStart()throws Exception{PlaybackController old=controller();new FinitePlaybackFixtures(old,5000,10000,false);launchArchive();assertNull(controller());assertNull(get(old,"player"));assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());screen.pause().stop();result(Activity.RESULT_OK,new Intent().putExtra("archive_live",true).putExtra("source",row.sourceId).putExtra("channel_key",row.key));assertNull(controller());assertTrue((Boolean)get(activity,"resumeAutoplay"));assertEquals(row.key,((StoredChannel)get(activity,"selectedRow")).key);screen.start();assertNull(controller());screen.resume().visible();drain();assertNotNull(controller());assertEquals(PlaybackController.State.LOCKED,controller().state());assertTrue(controller().wantsPlayback());}
    @Test public void returningWithoutExplicitLiveKeepsPauseIntent()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,false);launchArchive();screen.pause().stop();result(Activity.RESULT_CANCELED,null);assertNull(controller());assertFalse((Boolean)get(activity,"resumeAutoplay"));screen.start().resume().visible();drain();assertEquals(PlaybackController.State.LOCKED,controller().state());assertFalse(controller().wantsPlayback());}
    @Test public void liveResultAfterOnStartStillWaitsForOnResume()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,false);launchArchive();screen.pause().stop();screen.start();assertNull(controller());result(Activity.RESULT_OK,new Intent().putExtra("archive_live",true).putExtra("source",row.sourceId).putExtra("channel_key",row.key));assertNull(controller());assertTrue((Boolean)get(activity,"resumeAutoplay"));screen.resume().visible();drain();assertTrue(controller().wantsPlayback());}
    @Test public void unavailableReturnChannelDoesNotReplacePausedSelection()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,false);launchArchive();screen.pause().stop();screen.start();result(Activity.RESULT_OK,new Intent().putExtra("archive_live",true).putExtra("source","removed").putExtra("channel_key","missing"));assertNull(controller());assertEquals(row.key,((StoredChannel)get(activity,"selectedRow")).key);assertFalse((Boolean)get(activity,"resumeAutoplay"));screen.resume().visible();drain();assertFalse(controller().wantsPlayback());}
    @Test public void reminderNewIntentWaitsForForegroundThenOpensExplicitLive()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,false);vod().performClick();screen.pause().stop();call("onNewIntent",new Class<?>[]{Intent.class},new Intent().putExtra("reminder_live",true).putExtra("source",row.sourceId).putExtra("channel_key",row.key));drain();assertNull(controller());screen.start();assertNull(controller());screen.resume().visible();drain();assertEquals(row.key,((StoredChannel)get(activity,"selectedRow")).key);assertEquals(PlaybackController.State.LOCKED,controller().state());assertTrue(controller().wantsPlayback());assertFalse(activity.getIntent().hasExtra("reminder_live"));}
    @Test public void catalogueAndTuneWhileAwayCannotCreateBackgroundPlayer()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,true);vod().performClick();call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));assertNull(controller());Channel selected=(Channel)get(activity,"selected");assertNotNull(selected);call("tune",new Class<?>[]{Channel.class,boolean.class},selected,false);assertNull(controller());assertFalse((Boolean)get(activity,"resumeAutoplay"));}
    private void startWithoutSchedule(int state)throws Exception{call("clearLostLiveChannel",new Class<?>[]{});assertNull(controller());app.lunatv.player.ui.GuideGridView grid=(app.lunatv.player.ui.GuideGridView)get(activity,"guideGrid");grid.measure(View.MeasureSpec.makeMeasureSpec(1280,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY));grid.layout(0,0,1280,720);grid.setCatalogue(System.currentTimeMillis()-30*86400000L,1,1,java.util.Collections.singletonList("Archive"),java.util.Collections.emptyList(),0,false);Object viewport=get(grid,"viewport");assertTrue("Grid must have a pending EPG request",(Boolean)get(viewport,"loading"));if(state!=0){long ticket=(Long)get(viewport,"ticket");int first=(Integer)get(grid,"first"),count=(Integer)get(viewport,"count");grid.accept(ticket,first,state==1?java.util.Collections.nCopies(count,java.util.Collections.emptyList()):null);}assertTrue("Grid must receive focus before OK",grid.requestFocus());int key=KeyEvent.KEYCODE_DPAD_CENTER;activity.dispatchKeyEvent(new KeyEvent(100,101,KeyEvent.ACTION_DOWN,key,0));assertNull(controller());activity.dispatchKeyEvent(new KeyEvent(100,102,KeyEvent.ACTION_DOWN,key,2));activity.dispatchKeyEvent(new KeyEvent(100,103,KeyEvent.ACTION_UP,key,0));assertNotNull(controller());assertEquals(row.key,((StoredChannel)get(activity,"selectedRow")).key);assertFalse("First OK keeps the existing preview behavior",(Boolean)get(activity,"full"));assertEquals(PlaybackController.State.LOCKED,controller().state());PlaybackController first=controller();activity.dispatchKeyEvent(new KeyEvent(200,201,KeyEvent.ACTION_DOWN,key,0));assertFalse((Boolean)get(activity,"full"));activity.dispatchKeyEvent(new KeyEvent(200,202,KeyEvent.ACTION_UP,key,0));assertTrue((Boolean)get(activity,"full"));assertSame(first,controller());}
    @Test public void remoteOkStartsChannelWithEmptyEpgInPastWindow()throws Exception{startWithoutSchedule(1);}
    @Test public void remoteOkStartsChannelWhileEpgIsStillLoading()throws Exception{startWithoutSchedule(0);}
    @Test public void remoteOkStartsChannelAfterEpgReadFailed()throws Exception{startWithoutSchedule(2);}
    @Test public void pendingTimeshiftIntentIsCapturedBeforeRequestInvalidation()throws Exception{new FinitePlaybackFixtures(controller(),5000,10000,true);TimeshiftNavigation nav=(TimeshiftNavigation)get(activity,"timeshiftNavigation");TimeshiftNavigation.Request pending=nav.request(500,false);vod().performClick();assertFalse(nav.current(pending));assertFalse(nav.pending());assertFalse(nav.local());assertFalse((Boolean)get(activity,"resumeAutoplay"));assertNull(controller());screen.pause().stop();screen.start().resume().visible();drain();assertFalse(controller().wantsPlayback());assertNull(get(activity,"timeshiftPlayback"));}
    @Test public void activeTimeshiftLeaseIsReleasedBeforeReturningToLive()throws Exception{try(TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),new TimeshiftLimits(8,3000,4,0,3))){long generation=ring.generation();ring.append(generation,new ByteArrayInputStream(new byte[]{1,2,3,4}),4,0,1000);TimeshiftPlayback range=new TimeshiftPlayback(ring,generation);ring.reset();assertEquals(4,ring.bytes());set(activity,"timeshiftPlayback",range);TimeshiftNavigation nav=(TimeshiftNavigation)get(activity,"timeshiftNavigation");TimeshiftNavigation.Request request=nav.request(500,true);assertTrue(nav.accept(request,0,1000).accepted);new FinitePlaybackFixtures(controller(),500,1000,true);vod().performClick();assertNull(controller());assertNull(get(activity,"timeshiftPlayback"));assertFalse(nav.local());TimeshiftService service=(TimeshiftService)get(activity,"timeshift");((ExecutorService)get(service,"controls")).submit(()->{}).get(5,TimeUnit.SECONDS);assertEquals(0,ring.bytes());assertEquals(TimeshiftService.Phase.STOPPED,service.status().phase);assertTrue((Boolean)get(activity,"resumeAutoplay"));screen.pause().stop();screen.start().resume().visible();drain();assertNull(get(activity,"timeshiftPlayback"));assertTrue(controller().wantsPlayback());}}

    @Test public void failedTimeshiftReplacementAtEndDoesNotReplayOldRangeOnResume()throws Exception{
        try(TimeshiftRing ring=new TimeshiftRing(temp.newFolder(),new TimeshiftLimits(8,3000,4,0,3))){
            long g=ring.generation();ring.append(g,new ByteArrayInputStream(new byte[]{1,2,3,4}),4,0,1000);
            TimeshiftPlayback range=new TimeshiftPlayback(ring,g);set(activity,"timeshiftPlayback",range);
            TimeshiftNavigation nav=(TimeshiftNavigation)get(activity,"timeshiftNavigation");assertTrue(nav.accept(nav.request(500,true),0,1000).accepted);
            FinitePlaybackFixtures fake=new FinitePlaybackFixtures(controller(),1000,1000,true);
            TimeshiftNavigation.Request pending=nav.request(800,true);fake.playbackState=androidx.media3.common.Player.STATE_ENDED;FinitePlaybackFixtures.sync(controller());
            assertFalse(nav.waiting());assertTrue(nav.current(pending));
            call("pausePlayback",new Class<?>[]{boolean.class},true);assertEquals(PlaybackController.State.ENDED,controller().state());assertFalse(nav.wantsPlayback());
            TimeshiftService service=(TimeshiftService)get(activity,"timeshift");set(activity,"timeshiftToken",service.status().token);
            call("requestTimeshift",new Class<?>[]{TimeshiftNavigation.Request.class,TimeshiftService.Status.class},pending,service.status());
            ((ExecutorService)get(service,"controls")).submit(()->{}).get(5,TimeUnit.SECONDS);Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(nav.pending());assertTrue(nav.waiting());assertEquals(1000,nav.absolutePosition(0));assertFalse(nav.wantsPlayback());
            call("pausePlayback",new Class<?>[]{boolean.class},false);assertTrue(nav.wantsPlayback());assertEquals(PlaybackController.State.ENDED,controller().state());assertEquals(0,fake.plays);
            call("returnToLive",new Class<?>[]{});drain();assertFalse(nav.local());assertNull(get(activity,"timeshiftPlayback"));assertTrue(controller().wantsPlayback());
            ((ExecutorService)get(service,"controls")).submit(()->{}).get(5,TimeUnit.SECONDS);
        }
    }
    private android.app.AlertDialog confirmTimeshiftChange(Runnable change)throws Exception{
        call("changeTimeshiftSettings",new Class<?>[]{Runnable.class},change);
        android.app.AlertDialog dialog=(android.app.AlertDialog)get(activity,"timeshiftSettingsDialog");assertNotNull(dialog);assertTrue(dialog.isShowing());return dialog;
    }
    private void confirmTimeshift(android.app.AlertDialog dialog){
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
    @Test public void timeshiftConfirmationReplacedDialogCannotApplyOrClearNewDialog()throws Exception{
        java.util.concurrent.atomic.AtomicInteger oldChanges=new java.util.concurrent.atomic.AtomicInteger(),newChanges=new java.util.concurrent.atomic.AtomicInteger();
        android.app.AlertDialog old=confirmTimeshiftChange(oldChanges::incrementAndGet);
        android.app.AlertDialog current=confirmTimeshiftChange(newChanges::incrementAndGet);
        assertFalse(old.isShowing());confirmTimeshift(old);assertEquals(0,oldChanges.get());assertSame(current,get(activity,"timeshiftSettingsDialog"));assertTrue(current.isShowing());
        confirmTimeshift(current);assertEquals(1,newChanges.get());assertNull(get(activity,"timeshiftSettingsDialog"));
        confirmTimeshift(current);assertEquals(1,newChanges.get());drain();
    }
    @Test public void timeshiftConfirmationCannotResetPlaybackAfterHomeReturn()throws Exception{
        java.util.concurrent.atomic.AtomicInteger changes=new java.util.concurrent.atomic.AtomicInteger();
        android.app.AlertDialog old=confirmTimeshiftChange(changes::incrementAndGet);
        screen.pause().stop();assertFalse(old.isShowing());assertNull(get(activity,"timeshiftSettingsDialog"));
        screen.start().resume().visible();drain();PlaybackController current=controller();long generation=(Long)get(current,"generation");
        confirmTimeshift(old);assertEquals(0,changes.get());assertSame(current,controller());assertEquals(generation,((Long)get(current,"generation")).longValue());
        android.app.AlertDialog fresh=confirmTimeshiftChange(changes::incrementAndGet);confirmTimeshift(fresh);assertEquals(1,changes.get());drain();
    }
    @Test public void timeshiftConfirmationIsInvalidatedWhenPlaybackSessionChanges()throws Exception{
        java.util.concurrent.atomic.AtomicInteger changes=new java.util.concurrent.atomic.AtomicInteger();
        android.app.AlertDialog old=confirmTimeshiftChange(changes::incrementAndGet);
        Channel selected=(Channel)get(activity,"selected");call("tune",new Class<?>[]{Channel.class,boolean.class},selected,false);drain();
        assertFalse(old.isShowing());assertNull(get(activity,"timeshiftSettingsDialog"));long generation=(Long)get(controller(),"generation");
        confirmTimeshift(old);assertEquals(0,changes.get());assertEquals(generation,((Long)get(controller(),"generation")).longValue());assertFalse(controller().wantsPlayback());
    }
    @Test public void homeStopStartRetainsCatalogueAndFocusWithoutReloadingIt()throws Exception{
        Object rows=get(activity,"shown");int count=((List<?>)rows).size();assertTrue(count>0);
        app.lunatv.player.ui.ChannelNavigation nav=(app.lunatv.player.ui.ChannelNavigation)get(activity,"navigation");String focus=nav.focusedIdentity();
        screen.pause().stop();assertSame(rows,get(activity,"shown"));assertEquals(count,((List<?>)get(get(activity,"guideGrid"),"names")).size());assertNull(controller());
        screen.start().resume().visible();drain();assertSame(rows,get(activity,"shown"));assertEquals(count,((List<?>)get(get(activity,"guideGrid"),"names")).size());assertEquals(focus,nav.focusedIdentity());assertEquals(row.key,((StoredChannel)get(activity,"selectedRow")).key);assertNotNull(controller());
    }
    @Test public void recreatedMainLoadsNavigationMetadataAndAllowsRemoteWithoutEpg()throws Exception{
        set(AppServices.get(activity),"sources",new SourceService(fixture.db));screen.recreate();activity=screen.get();drain();
        assertFalse(((List<?>)get(activity,"shown")).isEmpty());java.util.Map<?,StoredChannel> rows=(java.util.Map<?,StoredChannel>)get(activity,"channelRows");assertFalse(rows.isEmpty());for(StoredChannel item:rows.values()){assertFalse(item.protectedLoaded);assertEquals("",item.channel.url);}
        startWithoutSchedule(1);
    }
    @Test public void metadataRefreshChecksSelectedChannelWithoutRetuningUnchangedStream()throws Exception{
        PlaybackController old=controller();call("showChannels",new Class<?>[]{List.class},fixture.db.navigationChannels());drain();assertSame(old,controller());StoredChannel current=(StoredChannel)get(activity,"selectedRow");assertTrue(current.protectedLoaded);assertEquals(row.channel.url,current.channel.url);assertEquals(row.key,current.key);
    }
    @Test public void removedSelectedChannelDuringMetadataRefreshClearsOnlyPlayback()throws Exception{
        fixture.db.hideChannel(row.sourceId,row.key,true);call("showChannels",new Class<?>[]{List.class},fixture.db.navigationChannels());drain();assertNull(controller());assertNull(get(activity,"selectedRow"));assertTrue(((List<?>)get(activity,"shown")).isEmpty());
    }

    @Test public void programmeDetailsHydrateOnlyChosenMetadataChannelBeforeArchiveAction()throws Exception{
        call("clearLostLiveChannel",new Class<?>[]{});List<StoredChannel> metadata=fixture.db.navigationChannels();call("showChannels",new Class<?>[]{List.class},metadata);AppServices.get(activity).catchupSettings.setEnabled(true);
        long now=System.currentTimeMillis();EpgProgramme programme=new EpgProgramme("channel",now-7200000,now-3600000,"Past","","","");call("showArchiveProgramme",new Class<?>[]{StoredChannel.class,EpgProgramme.class,String.class},metadata.get(0),programme,"Details");drain();
        android.app.AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();assertNotNull(dialog);assertTrue(dialog.isShowing());assertEquals(activity.getString(R.string.archive_play),dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).getText().toString());StoredChannel current=((java.util.Map<Channel,StoredChannel>)get(activity,"channelRows")).get(((List<Channel>)get(activity,"shown")).get(0));assertTrue(current.protectedLoaded);assertFalse(current.channel.catchupSource.isEmpty());assertNull(get(activity,"selectedRow"));dialog.dismiss();
    }

    @Test public void metadataRefreshRetunesChangedProtectedHeaders()throws Exception{
        long generation=(Long)get(controller(),"generation");Channel c=row.channel;Channel updated=new Channel(c.name,c.url,c.group,c.tvgId,c.logo,c.providerId,c.number,c.catchup,c.catchupSource,c.catchupDays,java.util.Collections.singletonMap("User-Agent","Changed"),c.attributes);fixture.db.replace(fixture.config.source,new Playlist(java.util.Collections.singletonList(updated),java.util.Collections.emptyList(),java.util.Collections.emptyMap()));
        call("showChannels",new Class<?>[]{List.class},fixture.db.navigationChannels());drain();assertTrue((Long)get(controller(),"generation")>generation);assertEquals("Changed",((StoredChannel)get(activity,"selectedRow")).channel.headers.get("User-Agent"));
    }
    @Test public void olderSelectedRowReadCannotRestoreRemovedCatalogue()throws Exception{
        CountDownLatch blocked=new CountDownLatch(1),release=new CountDownLatch(1);((ExecutorService)get(activity,"io")).execute(()->{blocked.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException ignored){}});assertTrue(blocked.await(5,TimeUnit.SECONDS));
        try{call("showChannels",new Class<?>[]{List.class},fixture.db.navigationChannels());call("showChannels",new Class<?>[]{List.class},java.util.Collections.emptyList());}finally{release.countDown();}drain();assertTrue(((List<?>)get(activity,"shown")).isEmpty());assertNull(get(activity,"selectedRow"));assertNull(controller());
    }

    @Test public void recreatedMainRetriesFailedCatalogueOnHomeReturn()throws Exception{
        set(AppServices.get(activity),"sources",new SourceService(fixture.db));
        fixture.db.getWritableDatabase().execSQL("ALTER TABLE channels RENAME TO channels_temporarily_unavailable");
        try{
            screen.recreate();activity=screen.get();drain();
            assertFalse((Boolean)get(activity,"registryLoaded"));
            assertTrue(((List<?>)get(activity,"shown")).isEmpty());
            assertEquals(View.VISIBLE,((View)get(activity,"retryCatalogue")).getVisibility());
            screen.pause().stop();
        }finally{fixture.db.getWritableDatabase().execSQL("ALTER TABLE channels_temporarily_unavailable RENAME TO channels");}
        screen.start().resume().visible();drain();
        assertTrue((Boolean)get(activity,"registryLoaded"));
        assertFalse(((List<?>)get(activity,"shown")).isEmpty());
        assertEquals(View.GONE,((View)get(activity,"retryCatalogue")).getVisibility());
        assertNull(controller());
    }
    @Test public void failedRecreatedCatalogueCanBeRetriedWithoutAnotherHomeCycle()throws Exception{
        set(AppServices.get(activity),"sources",new SourceService(fixture.db));
        fixture.db.getWritableDatabase().execSQL("ALTER TABLE channels RENAME TO channels_temporarily_unavailable");
        try{
            screen.recreate();activity=screen.get();drain();
            assertFalse((Boolean)get(activity,"registryLoaded"));
            assertEquals(View.VISIBLE,((View)get(activity,"retryCatalogue")).getVisibility());
        }finally{fixture.db.getWritableDatabase().execSQL("ALTER TABLE channels_temporarily_unavailable RENAME TO channels");}
        ((View)get(activity,"retryCatalogue")).performClick();drain();
        assertTrue((Boolean)get(activity,"registryLoaded"));
        assertFalse(((List<?>)get(activity,"shown")).isEmpty());
        assertEquals(View.GONE,((View)get(activity,"retryCatalogue")).getVisibility());
        assertNull(controller());
    }

    private app.lunatv.player.ui.ChannelDrawer openDrawerForKeys()throws Exception{
        call("setFull",new Class<?>[]{boolean.class},true);
        call("openChannelDrawer",new Class<?>[]{});
        app.lunatv.player.ui.ChannelDrawer drawer=(app.lunatv.player.ui.ChannelDrawer)get(activity,"channelDrawer");
        assertTrue(drawer.isOpen());return drawer;
    }
    @Test public void settingsBlockPlayerShortcutsAndHeldMediaCannotReachVideo()throws Exception{
        call("setFull",new Class<?>[]{boolean.class},true);call("hideOsd",new Class<?>[]{});
        PlaybackController original=controller();boolean play=original.wantsPlayback();
        call("openSettings",new Class<?>[]{});app.lunatv.player.ui.SettingsPanel settings=(app.lunatv.player.ui.SettingsPanel)get(activity,"settingsPanel");assertTrue(settings.isOpen());
        for(int key:new int[]{KeyEvent.KEYCODE_MEDIA_STOP,KeyEvent.KEYCODE_MEDIA_NEXT,KeyEvent.KEYCODE_MEDIA_PREVIOUS,KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD,KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,KeyEvent.KEYCODE_MEDIA_STEP_FORWARD,KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD,KeyEvent.KEYCODE_INFO}){
            assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,key)));assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key)));
        }
        int key=KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;assertTrue(activity.dispatchKeyEvent(new KeyEvent(1,2,KeyEvent.ACTION_DOWN,key,0)));settings.close();call("hideOsd",new Class<?>[]{});
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(1,3,KeyEvent.ACTION_DOWN,key,1)));assertEquals(View.GONE,((View)get(activity,"osd")).getVisibility());
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(1,4,KeyEvent.ACTION_UP,key,0)));assertSame(original,controller());assertEquals(play,original.wantsPlayback());
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(5,6,KeyEvent.ACTION_DOWN,key,0)));assertEquals(View.VISIBLE,((View)get(activity,"osd")).getVisibility());activity.dispatchKeyEvent(new KeyEvent(5,7,KeyEvent.ACTION_UP,key,0));
    }
    @Test public void drawerLeavesSystemAndUnrecognizedKeysToAndroid()throws Exception{
        app.lunatv.player.ui.ChannelDrawer drawer=openDrawerForKeys();
        for(int key:new int[]{KeyEvent.KEYCODE_HOME,KeyEvent.KEYCODE_POWER,KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP,KeyEvent.KEYCODE_TV_INPUT,KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,KeyEvent.KEYCODE_VOLUME_MUTE,KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_ASSIST,KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_MENU,KeyEvent.KEYCODE_UNKNOWN}){
            assertFalse("drawer down "+key,drawer.handleKey(key,new KeyEvent(KeyEvent.ACTION_DOWN,key)));
            assertFalse("drawer up "+key,drawer.handleKey(key,new KeyEvent(KeyEvent.ACTION_UP,key)));
        }
        assertTrue(drawer.isOpen());
    }
    @Test public void drawerConsumesPlayerShortcutsWithoutRetuningOrPausing()throws Exception{
        app.lunatv.player.ui.ChannelDrawer drawer=openDrawerForKeys();
        PlaybackController current=controller();boolean play=current.wantsPlayback();
        String keyBefore=((StoredChannel)get(activity,"selectedRow")).key;
        for(int key:new int[]{KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_MEDIA_PLAY,KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP,KeyEvent.KEYCODE_MEDIA_NEXT,KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD,
            KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,KeyEvent.KEYCODE_MEDIA_STEP_FORWARD,KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD}){
            assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,key)));
            assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key)));
        }
        assertSame(current,controller());assertEquals(play,current.wantsPlayback());
        assertEquals(keyBefore,((StoredChannel)get(activity,"selectedRow")).key);assertTrue(drawer.isOpen());
    }

    @Test public void automaticEpgWaitsUntilInitialCatalogueIsApplied()throws Exception{
        drain();Runnable tick=(Runnable)get(activity,"guideAutoTick");
        android.os.Handler handler=(android.os.Handler)get(activity,"uiHandler");handler.removeCallbacks(tick);
        set(activity,"registryLoaded",false);set(activity,"startupNavigationPending",true);
        tick.run();assertFalse((Boolean)get(activity,"guideBusy"));handler.removeCallbacks(tick);
        set(activity,"registryLoaded",true);
        tick.run();assertFalse((Boolean)get(activity,"guideBusy"));handler.removeCallbacks(tick);
        set(activity,"startupNavigationPending",false);
        tick.run();assertTrue((Boolean)get(activity,"guideBusy"));handler.removeCallbacks(tick);
        drain();assertFalse((Boolean)get(activity,"guideBusy"));
    }

    @Test public void drawerLongOkOpensHighlightedChannelContextWithoutTuningAndShortOkStillTunes()throws Exception{
        Channel second=new Channel("Other channel","https://example.test/other",row.channel.group,"other","","other","2","","",0,java.util.Collections.emptyMap(),java.util.Collections.emptyMap());
        fixture.db.replace(fixture.config.source,new Playlist(java.util.Arrays.asList(row.channel,second),java.util.Collections.emptyList(),java.util.Collections.emptyMap()));
        call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));drain();
        PlaybackController original=controller();String selectedKey=((StoredChannel)get(activity,"selectedRow")).key;
        app.lunatv.player.ui.ChannelDrawer drawer=openDrawerForKeys();List<StoredChannel> rows=(List<StoredChannel>)get(drawer,"channels");
        int other=rows.get(0).key.equals(selectedKey)?1:0;android.widget.ListView list=(android.widget.ListView)get(drawer,"list");list.setSelection(other);Shadows.shadowOf(Looper.getMainLooper()).idle();
        int key=KeyEvent.KEYCODE_DPAD_CENTER;long held=100+ViewConfiguration.getLongPressTimeout();
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(100,101,KeyEvent.ACTION_DOWN,key,0)));assertTrue(drawer.isOpen());assertSame(original,controller());
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(100,held,KeyEvent.ACTION_DOWN,key,1)));assertFalse(drawer.isOpen());
        app.lunatv.player.ui.SettingsPanel settings=(app.lunatv.player.ui.SettingsPanel)get(activity,"settingsPanel");assertTrue(settings.isOpen());
        List<?> actions=(List<?>)get(settings,"buttons");assertTrue(((View)actions.get(0)).getContentDescription().toString().contains("Other channel"));
        activity.dispatchKeyEvent(new KeyEvent(100,held+1,KeyEvent.ACTION_DOWN,key,2));activity.dispatchKeyEvent(new KeyEvent(100,held+2,KeyEvent.ACTION_UP,key,0));
        assertSame(original,controller());assertEquals(selectedKey,((StoredChannel)get(activity,"selectedRow")).key);activity.onBackPressed();assertFalse(settings.isOpen());
        drawer=openDrawerForKeys();list=(android.widget.ListView)get(drawer,"list");list.setSelection(other);Shadows.shadowOf(Looper.getMainLooper()).idle();
        activity.dispatchKeyEvent(new KeyEvent(1000,1001,KeyEvent.ACTION_DOWN,key,0));assertTrue(drawer.isOpen());activity.dispatchKeyEvent(new KeyEvent(1000,1002,KeyEvent.ACTION_UP,key,0));assertFalse(drawer.isOpen());assertNotEquals(selectedKey,((StoredChannel)get(activity,"selectedRow")).key);
    }
    @Test public void guideLongOkOpensChannelContextWithoutStartingOrRetuning()throws Exception{
        PlaybackController original=controller();String selectedKey=((StoredChannel)get(activity,"selectedRow")).key;
        app.lunatv.player.ui.GuideGridView grid=(app.lunatv.player.ui.GuideGridView)get(activity,"guideGrid");grid.showNow();assertTrue(grid.requestFocus());
        int key=KeyEvent.KEYCODE_ENTER;long held=100+ViewConfiguration.getLongPressTimeout();activity.dispatchKeyEvent(new KeyEvent(100,101,KeyEvent.ACTION_DOWN,key,0));assertFalse((Boolean)get(activity,"full"));
        activity.dispatchKeyEvent(new KeyEvent(100,held,KeyEvent.ACTION_UP,key,0));app.lunatv.player.ui.SettingsPanel settings=(app.lunatv.player.ui.SettingsPanel)get(activity,"settingsPanel");assertTrue(settings.isOpen());assertSame(original,controller());assertEquals(selectedKey,((StoredChannel)get(activity,"selectedRow")).key);activity.onBackPressed();assertFalse(settings.isOpen());assertFalse((Boolean)get(activity,"full"));
    }
    @Test public void drawerInfoOpensSharedContextForFocusedNonPlayingChannelWithoutTuning()throws Exception{
        Channel second=new Channel("Other channel","https://example.test/other",row.channel.group,"other","",
            "other","2","","",0,java.util.Collections.emptyMap(),java.util.Collections.emptyMap());
        fixture.db.replace(fixture.config.source,new Playlist(java.util.Arrays.asList(row.channel,second),java.util.Collections.emptyList(),java.util.Collections.emptyMap()));
        call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));drain();
        PlaybackController original=controller();String selectedKey=((StoredChannel)get(activity,"selectedRow")).key;
        app.lunatv.player.ui.ChannelDrawer drawer=openDrawerForKeys();
        List<StoredChannel> rows=(List<StoredChannel>)get(drawer,"channels");
        int other=-1;for(int i=0;i<rows.size();i++)if(!rows.get(i).key.equals(selectedKey))other=i;
        assertTrue(other>=0);android.widget.ListView list=(android.widget.ListView)get(drawer,"list");list.setSelection(other);
        // Deliver native layout before querying the selected position.
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(other,list.getSelectedItemPosition());
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_INFO)));
        assertFalse(drawer.isOpen());
        app.lunatv.player.ui.SettingsPanel settings=(app.lunatv.player.ui.SettingsPanel)get(activity,"settingsPanel");assertTrue(settings.isOpen());
        List<?> actions=(List<?>)get(settings,"buttons");assertFalse(actions.isEmpty());
        assertTrue(((View)actions.get(0)).getContentDescription().toString().contains("Other channel"));
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(1,2,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_INFO,1)));
        assertTrue(activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_INFO)));
        assertSame(original,controller());assertEquals(selectedKey,((StoredChannel)get(activity,"selectedRow")).key);
        activity.onBackPressed();assertFalse(settings.isOpen());assertTrue((Boolean)get(activity,"full"));assertSame(original,controller());
    }
    @Test public void drawerRefreshReturnsFromDetailsWhenFocusedChannelDisappears()throws Exception{
        Channel second=new Channel("Other channel","https://example.test/other",row.channel.group,"other","",
            "other","2","","",0,java.util.Collections.emptyMap(),java.util.Collections.emptyMap());
        fixture.db.replace(fixture.config.source,new Playlist(java.util.Arrays.asList(row.channel,second),java.util.Collections.emptyList(),java.util.Collections.emptyMap()));
        call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));drain();
        PlaybackController original=controller();String selectedKey=((StoredChannel)get(activity,"selectedRow")).key;
        app.lunatv.player.ui.ChannelDrawer drawer=openDrawerForKeys();
        android.widget.ListView list=(android.widget.ListView)get(drawer,"list");
        List<StoredChannel> rows=(List<StoredChannel>)get(drawer,"channels");
        assertEquals(2,rows.size());int other=rows.get(0).key.equals(selectedKey)?1:0;
        list.setSelection(1-other);
        int move=other==0?KeyEvent.KEYCODE_DPAD_UP:KeyEvent.KEYCODE_DPAD_DOWN;
        assertTrue(drawer.handleKey(move,new KeyEvent(KeyEvent.ACTION_DOWN,move)));
        assertEquals(other,list.getSelectedItemPosition());
        int right=KeyEvent.KEYCODE_DPAD_RIGHT;
        assertTrue(drawer.handleKey(right,new KeyEvent(KeyEvent.ACTION_DOWN,right)));
        assertTrue(drawer.handleKey(right,new KeyEvent(KeyEvent.ACTION_DOWN,right)));
        assertEquals(2,((Integer)get(drawer,"zone")).intValue());
        drawer.refresh();assertEquals(2,((Integer)get(drawer,"zone")).intValue());
        fixture.db.replace(fixture.config.source,new Playlist(java.util.Collections.singletonList(row.channel),java.util.Collections.emptyList(),java.util.Collections.emptyMap()));
        call("showChannels",new Class<?>[]{List.class},fixture.db.channels(null,false,false));drain();
        assertTrue(drawer.isOpen());assertEquals(0,((Integer)get(drawer,"zone")).intValue());assertTrue(list.hasFocus());
        assertSame(original,controller());assertEquals(selectedKey,((StoredChannel)get(activity,"selectedRow")).key);
        drawer.back();assertFalse(drawer.isOpen());
    }
    @Test public void drawerInfoInGroupsAndProgrammeZoneDoesNotOpenChannelContext()throws Exception{
        app.lunatv.player.ui.ChannelDrawer drawer=openDrawerForKeys();
        app.lunatv.player.ui.SettingsPanel settings=(app.lunatv.player.ui.SettingsPanel)get(activity,"settingsPanel");
        assertTrue(drawer.handleKey(KeyEvent.KEYCODE_DPAD_LEFT,new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_LEFT)));
        assertTrue(drawer.handleKey(KeyEvent.KEYCODE_INFO,new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_INFO)));
        assertTrue(drawer.isOpen());assertFalse(settings.isOpen());
        drawer.close();drawer=openDrawerForKeys();set(drawer,"zone",1);
        assertTrue(drawer.handleKey(KeyEvent.KEYCODE_INFO,new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_INFO)));
        assertTrue(drawer.isOpen());assertFalse(settings.isOpen());
        set(drawer,"zone",0);
        assertTrue(drawer.handleKey(KeyEvent.KEYCODE_INFO,new KeyEvent(1,2,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_INFO,2)));
        assertTrue(drawer.isOpen());assertFalse(settings.isOpen());
    }
}
