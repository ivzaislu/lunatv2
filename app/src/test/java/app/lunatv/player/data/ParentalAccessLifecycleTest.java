package app.lunatv.player.data;

import android.app.*;
import android.content.Context;
import android.os.Looper;
import android.view.*;
import android.widget.EditText;
import app.lunatv.player.ui.ParentalAccess;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ParentalAccessLifecycleTest {
    public static class Screen extends Activity {
        @Override public void onCreate(android.os.Bundle state){setTheme(android.R.style.Theme_Material);super.onCreate(state);}
    }
    private ActivityController<Screen> screen;private Screen activity;private ParentalService service;private ParentalAccess access;
    private CountDownLatch hashing,release;private final AtomicBoolean slow=new AtomicBoolean();
    @Before public void setup(){
        Application app=RuntimeEnvironment.getApplication();android.content.SharedPreferences store=app.getSharedPreferences("parental-access",Context.MODE_PRIVATE);store.edit().clear().commit();
        service=new ParentalService(store,SecretCipherTest.testCipher(),(pin,salt)->{
            if(slow.get()){hashing.countDown();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException cancelled){/* Return a late result deliberately; owner revocation must still reject it. */}}
            return PinHash.derive(pin,salt,2);
        },()->0L);
        assertEquals(ParentalService.Status.OK,service.setPin(null,"1234".toCharArray(),"1234".toCharArray()).status);
        access=new ParentalAccess(app,service);screen=Robolectric.buildActivity(Screen.class).setup();activity=screen.get();
    }
    @After public void cleanup(){if(release!=null)release.countDown();if(screen!=null)screen.pause().stop().destroy();}
    private static EditText field(View view){if(view instanceof EditText)return (EditText)view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){EditText found=field(group.getChildAt(i));if(found!=null)return found;}}return null;}
    private static EditText field(AlertDialog dialog){EditText found=field(dialog.getWindow().getDecorView());assertNotNull(found);return found;}
    private void submit(AlertDialog dialog){field(dialog).setText("1234");dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();}
    private void drainWorker()throws Exception{CountDownLatch done=new CountDownLatch(1);access.execute(done::countDown);assertTrue(done.await(5,TimeUnit.SECONDS));}
    private void deliver()throws Exception{drainWorker();Shadows.shadowOf(Looper.getMainLooper()).idle();}
    @Test public void twoControllersSharePromptAndGrantButManualLockRevokes()throws Exception{
        AtomicInteger yes=new AtomicInteger(),no=new AtomicInteger();access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();
        access.request(activity,yes::incrementAndGet,no::incrementAndGet);assertSame(dialog,ShadowAlertDialog.getLatestAlertDialog());submit(dialog);deliver();assertEquals(2,yes.get());assertEquals(0,no.get());assertTrue(access.allowed(activity));assertFalse(dialog.isShowing());
        service.lock();assertFalse(access.allowed(activity));access.request(activity,yes::incrementAndGet,no::incrementAndGet);assertNotSame(dialog,ShadowAlertDialog.getLatestAlertDialog());assertEquals(2,yes.get());
    }
    @Test public void completedPlaybackPinCannotVerifyAgainOrRevokeGrant()throws Exception{
        AtomicInteger yes=new AtomicInteger(),no=new AtomicInteger();access.request(activity,yes::incrementAndGet,no::incrementAndGet);
        AlertDialog old=ShadowAlertDialog.getLatestAlertDialog();submit(old);deliver();assertTrue(access.allowed(activity));
        submit(old);deliver();assertTrue(access.allowed(activity));assertEquals(1,yes.get());assertEquals(0,no.get());
        service.lock();access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog fresh=ShadowAlertDialog.getLatestAlertDialog();assertNotSame(old,fresh);
        submit(old);deliver();assertTrue(fresh.isShowing());assertFalse(access.allowed(activity));assertEquals(1,yes.get());
        submit(fresh);deliver();assertTrue(access.allowed(activity));assertEquals(2,yes.get());assertEquals(0,no.get());
    }
    @Test public void dismissedPlaybackPinCannotCancelNewPromptWithSameOwner()throws Exception{
        AtomicInteger yes=new AtomicInteger(),no=new AtomicInteger();access.request(activity,yes::incrementAndGet,no::incrementAndGet);
        AlertDialog old=ShadowAlertDialog.getLatestAlertDialog();submit(old);deliver();service.lock();
        access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog fresh=ShadowAlertDialog.getLatestAlertDialog();
        // Deliver the old negative-button callback even though the original prompt has already finished.
        old.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(fresh.isShowing());assertEquals(0,no.get());submit(fresh);deliver();assertTrue(access.allowed(activity));assertEquals(2,yes.get());
    }
    @Test public void cancellingUnsubmittedPinClearsFieldAndRejectsAction(){
        AtomicInteger yes=new AtomicInteger(),no=new AtomicInteger();access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();EditText input=field(dialog);input.setText("1234");dialog.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,input.length());assertEquals(0,yes.get());assertEquals(1,no.get());assertFalse(access.allowed(activity));
    }
    @Test public void cancellingAfterVerificationBeforeUiDeliveryCannotGrant()throws Exception{
        AtomicInteger yes=new AtomicInteger(),no=new AtomicInteger();access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();submit(dialog);drainWorker();dialog.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,yes.get());assertEquals(1,no.get());assertFalse(access.allowed(activity));
        access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog next=ShadowAlertDialog.getLatestAlertDialog();assertNotSame(dialog,next);submit(next);deliver();assertEquals(1,yes.get());assertTrue(access.allowed(activity));
    }
    @Test public void stopDuringVerificationRejectsLateResultAndBackgroundRequest()throws Exception{
        hashing=new CountDownLatch(1);release=new CountDownLatch(1);slow.set(true);AtomicInteger yes=new AtomicInteger(),no=new AtomicInteger();
        access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();submit(dialog);assertTrue(hashing.await(5,TimeUnit.SECONDS));screen.pause().stop();release.countDown();deliver();assertFalse(dialog.isShowing());assertFalse(access.allowed(activity));assertEquals(0,yes.get());
        access.request(activity,yes::incrementAndGet,no::incrementAndGet);assertEquals(1,no.get());assertSame(dialog,ShadowAlertDialog.getLatestAlertDialog());screen.start().resume().visible();slow.set(false);
        access.request(activity,yes::incrementAndGet,no::incrementAndGet);AlertDialog next=ShadowAlertDialog.getLatestAlertDialog();assertNotSame(dialog,next);submit(next);deliver();assertEquals(1,yes.get());assertTrue(access.allowed(activity));
    }
    @Test public void changedPinRejectsQueuedOldProofWithoutCompletingPendingAction()throws Exception{
        AtomicInteger yes=new AtomicInteger();access.request(activity,yes::incrementAndGet,()->{});AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();submit(dialog);drainWorker();
        assertEquals(ParentalService.Status.OK,service.setPin("1234".toCharArray(),"5678".toCharArray(),"5678".toCharArray()).status);Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,yes.get());assertFalse(access.allowed(activity));assertTrue(dialog.isShowing());assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());field(dialog).setText("5678");dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();deliver();assertEquals(1,yes.get());assertTrue(access.allowed(activity));
    }
    @Test public void finishingScreenRejectsQueuedProof()throws Exception{
        AtomicInteger yes=new AtomicInteger();access.request(activity,yes::incrementAndGet,()->{});submit(ShadowAlertDialog.getLatestAlertDialog());drainWorker();activity.finish();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,yes.get());assertFalse(access.allowed(activity));
    }
    @Test public void stopAfterGrantRequiresNewPromptOnReturn()throws Exception{
        AtomicInteger yes=new AtomicInteger();access.request(activity,yes::incrementAndGet,()->{});submit(ShadowAlertDialog.getLatestAlertDialog());deliver();Object old=access.token(activity);assertTrue(service.allowed(old));screen.pause().stop();assertFalse(service.allowed(old));screen.start().resume().visible();assertFalse(access.allowed(activity));access.request(activity,yes::incrementAndGet,()->{});assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());assertNotSame(old,access.token(activity));assertEquals(1,yes.get());
    }
    @Test public void policyUiAddsRuleAndChangesModeWithCurrentPinOnly()throws Exception{
        AtomicInteger changed=new AtomicInteger();app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,changed::incrementAndGet);ParentalPolicy.Target target=ParentalPolicy.Target.channel("s","c");try{ui.target(target,"Channel");submit(ShadowAlertDialog.getLatestAlertDialog());deliver();assertTrue(service.policy().rules.containsKey(target));assertEquals(ParentalPolicy.Mode.ALL,service.policy().mode);ui.mode();ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null,1,1);submit(ShadowAlertDialog.getLatestAlertDialog());deliver();assertEquals(ParentalPolicy.Mode.SELECTED,service.policy().mode);assertEquals(2,changed.get());ui.rules(0);ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null,0,0);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();field(dialog).setText("0000");dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();deliver();assertTrue(service.policy().rules.containsKey(target));assertTrue(dialog.isShowing());submit(dialog);deliver();assertFalse(service.policy().rules.containsKey(target));}finally{ui.close();}
    }
    @Test public void sourceMutationNeedsFreshPinEvenWithVideoGrantAndDoesNotGrantVideo()throws Exception{
        Object owner=access.token(activity);assertTrue(service.grant(owner,service.verify("1234".toCharArray(),owner)));AtomicInteger writes=new AtomicInteger();app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,()->{});try{ui.authorize(writes::incrementAndGet);assertEquals(0,writes.get());AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();field(dialog).setText("0000");dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();deliver();assertEquals(0,writes.get());service.lock();submit(dialog);deliver();assertEquals(1,writes.get());assertFalse(access.allowed(activity));}finally{ui.close();}
    }
    @Test public void nativeAgeSettingsRequireCurrentPinForLimitAndUnknownChoice()throws Exception{app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,()->{});try{ui.age();ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null,3,3);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();field(dialog).setText("0000");dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();deliver();assertEquals(-1,service.policy().maxAge);submit(dialog);deliver();assertEquals(12,service.policy().maxAge);assertEquals(ParentalPolicy.Mode.ALL,service.policy().mode);assertTrue(service.policy().blockUnknownAge);ui.unknownAge();ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null,1,1);submit(ShadowAlertDialog.getLatestAlertDialog());deliver();assertFalse(service.policy().blockUnknownAge);assertEquals(12,service.policy().maxAge);}finally{ui.close();}}
    @Test public void queuedSourceAuthorizationCannotRunAfterPanelCloses()throws Exception{AtomicInteger writes=new AtomicInteger();app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,()->{});ui.authorize(writes::incrementAndGet);submit(ShadowAlertDialog.getLatestAlertDialog());drainWorker();ui.close();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,writes.get());assertFalse(access.allowed(activity));}
    @Test public void withdrawingOnePaneKeepsSharedPromptForOtherPane()throws Exception{Object a=new Object(),b=new Object();AtomicInteger first=new AtomicInteger(),second=new AtomicInteger(),denied=new AtomicInteger();access.request(activity,a,first::incrementAndGet,denied::incrementAndGet);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();access.request(activity,b,second::incrementAndGet,denied::incrementAndGet);access.withdraw(activity,a);assertTrue(dialog.isShowing());submit(dialog);deliver();assertEquals(0,first.get());assertEquals(1,second.get());assertEquals(0,denied.get());assertTrue(access.allowed(activity));}
    @Test public void withdrawingFinalPaneRejectsQueuedProofWithoutCallbacks()throws Exception{Object consumer=new Object();AtomicInteger called=new AtomicInteger();access.request(activity,consumer,called::incrementAndGet,called::incrementAndGet);AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();submit(dialog);drainWorker();access.withdraw(activity,consumer);Shadows.shadowOf(Looper.getMainLooper()).idle();assertFalse(dialog.isShowing());assertFalse(access.allowed(activity));assertEquals(0,called.get());}
    @Test public void sameConsumerReplacesPendingActionRatherThanDuplicatingIt()throws Exception{Object consumer=new Object();AtomicInteger old=new AtomicInteger(),latest=new AtomicInteger();access.request(activity,consumer,old::incrementAndGet,()->{});AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();access.request(activity,consumer,latest::incrementAndGet,()->{});assertSame(dialog,ShadowAlertDialog.getLatestAlertDialog());submit(dialog);deliver();assertEquals(0,old.get());assertEquals(1,latest.get());}
    @Test public void cancelledManagementAuthorizationReleasesPendingBackupPassword()throws Exception{AtomicInteger accepted=new AtomicInteger(),declined=new AtomicInteger();app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,()->{});try{ui.authorize(app.lunatv.player.R.string.bk_auth,accepted::incrementAndGet,declined::incrementAndGet);ShadowAlertDialog.getLatestAlertDialog().cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,accepted.get());assertEquals(1,declined.get());}finally{ui.close();}}

    @Test public void dismissedManagementPinCannotAuthorizeOrInterfereWithNewDialog()throws Exception{
        AtomicInteger oldAccepted=new AtomicInteger(),declined=new AtomicInteger(),newAccepted=new AtomicInteger();
        app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,()->{});
        try{
            ui.authorize(app.lunatv.player.R.string.pc_source_edit_guard,oldAccepted::incrementAndGet,declined::incrementAndGet);
            AlertDialog old=ShadowAlertDialog.getLatestAlertDialog();
            android.widget.Button oldButton=old.getButton(AlertDialog.BUTTON_POSITIVE);EditText oldField=field(old);
            old.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(1,declined.get());
            ui.authorize(newAccepted::incrementAndGet);AlertDialog fresh=ShadowAlertDialog.getLatestAlertDialog();assertNotSame(old,fresh);
            oldField.setText("1234");oldButton.performClick();deliver();
            assertEquals(0,oldAccepted.get());assertEquals(0,newAccepted.get());assertTrue(fresh.isShowing());
            submit(fresh);deliver();assertEquals(1,newAccepted.get());assertFalse(access.allowed(activity));
        }finally{ui.close();}
    }
    @Test public void dismissedPolicyChooserCannotReplaceCurrentConfirmation()throws Exception{
        AtomicInteger changed=new AtomicInteger();
        app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,changed::incrementAndGet);
        try{
            ui.mode();AlertDialog old=ShadowAlertDialog.getLatestAlertDialog();android.widget.ListView oldList=old.getListView();
            old.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();
            ui.age();AlertDialog fresh=ShadowAlertDialog.getLatestAlertDialog();fresh.getListView().performItemClick(null,3,3);
            AlertDialog confirm=ShadowAlertDialog.getLatestAlertDialog();
            oldList.performItemClick(null,1,1);Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertSame(confirm,ShadowAlertDialog.getLatestAlertDialog());assertTrue(confirm.isShowing());
            submit(confirm);deliver();assertEquals(12,service.policy().maxAge);
            assertEquals(ParentalPolicy.Mode.ALL,service.policy().mode);assertEquals(1,changed.get());
        }finally{ui.close();}
    }
    @Test public void overlappingManagementRequestDoesNotReplaceActivePin()throws Exception{
        AtomicInteger accepted=new AtomicInteger(),other=new AtomicInteger(),declined=new AtomicInteger();
        app.lunatv.player.ui.ParentalPolicyUi ui=new app.lunatv.player.ui.ParentalPolicyUi(activity,service,access,()->{});
        try{
            ui.authorize(accepted::incrementAndGet);AlertDialog current=ShadowAlertDialog.getLatestAlertDialog();
            ui.authorize(app.lunatv.player.R.string.pc_source_edit_guard,other::incrementAndGet,declined::incrementAndGet);
            assertEquals(1,declined.get());assertSame(current,ShadowAlertDialog.getLatestAlertDialog());
            submit(current);deliver();assertEquals(1,accepted.get());assertEquals(0,other.get());
        }finally{ui.close();}
    }
}
