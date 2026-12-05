package app.lunatv.player.ui;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import app.lunatv.player.R;
import app.lunatv.player.data.AppServices;
import java.lang.reflect.*;
import java.util.*;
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
public class BackupActivityTest {
    private ActivityController<BackupActivity> screen;private BackupActivity activity;
    @Before public void setup()throws Exception{Field instance=AppServices.class.getDeclaredField("instance");instance.setAccessible(true);AppServices old=(AppServices)instance.get(null);if(old!=null)old.database.close();instance.set(null,null);Context context=RuntimeEnvironment.getApplication();context.deleteDatabase("lunatv.db");context.getSharedPreferences("parental",0).edit().clear().commit();screen=Robolectric.buildActivity(BackupActivity.class).setup();activity=screen.get();}
    @After public void cleanup()throws Exception{screen.pause().stop().destroy();AppServices.get(activity).database.close();Field instance=AppServices.class.getDeclaredField("instance");instance.setAccessible(true);instance.set(null,null);}
    private void click(int label){View found=find(activity.getWindow().getDecorView(),activity.getString(label));assertNotNull(found);found.performClick();}
    private static View find(View view,String label){if(view instanceof Button&&label.contentEquals(((Button)view).getText()))return view;if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View v=find(group.getChildAt(i),label);if(v!=null)return v;}}return null;}
    private static void fields(View view,List<EditText> result){if(view instanceof EditText)result.add((EditText)view);if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)fields(group.getChildAt(i),result);}}
    private void result(int request,int result,Intent intent)throws Exception{Method method=BackupActivity.class.getDeclaredMethod("onActivityResult",int.class,int.class,Intent.class);method.setAccessible(true);method.invoke(activity,request,result,intent);Shadows.shadowOf(Looper.getMainLooper()).idle();}
    @Test public void exportUsesCreateDocumentWithoutStoragePermission(){click(R.string.bk_export);Intent intent=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;assertEquals(Intent.ACTION_CREATE_DOCUMENT,intent.getAction());assertEquals("application/octet-stream",intent.getType());assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE));assertEquals("LunaTV-sources.lunabkp",intent.getStringExtra(Intent.EXTRA_TITLE));}
    @Test public void restoreUsesOpenDocumentAndCancellationDoesNotImport()throws Exception{click(R.string.bk_restore);Intent intent=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;assertEquals(Intent.ACTION_OPEN_DOCUMENT,intent.getAction());assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE));result(2,Activity.RESULT_CANCELED,null);assertTrue(AppServices.get(activity).sources.sources().isEmpty());}
    @Test public void passwordFormMasksDoesNotSaveAndRejectsShortPassword()throws Exception{click(R.string.bk_export);result(1,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/export")));AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(dialog);List<EditText> fields=new ArrayList<>();fields(dialog.getWindow().getDecorView(),fields);assertEquals(2,fields.size());for(EditText field:fields){assertFalse(field.isSaveEnabled());field.setText("short");}assertTrue((dialog.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();assertTrue(dialog.isShowing());for(EditText field:fields)assertEquals(0,field.length());dialog.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();assertTrue(AppServices.get(activity).sources.sources().isEmpty());}
    @Test public void importPasswordCanBeCancelledWithoutReadingDocument()throws Exception{click(R.string.bk_restore);result(2,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/import")));AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();List<EditText> fields=new ArrayList<>();fields(dialog.getWindow().getDecorView(),fields);assertEquals(1,fields.size());fields.get(0).setText("Backup-12345-pass");dialog.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,fields.get(0).length());assertTrue(AppServices.get(activity).sources.sources().isEmpty());}
    @Test public void settingsExportAndImportUseSeparateDocumentRequests()throws Exception{
        click(R.string.bk_settings_export);
        Intent create=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_CREATE_DOCUMENT,create.getAction());assertEquals("LunaTV-settings.lunabkp",create.getStringExtra(Intent.EXTRA_TITLE));
        result(3,Activity.RESULT_CANCELED,null);
        click(R.string.bk_settings_restore);
        Intent open=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,open.getAction());
        result(4,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/settings")));
        AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(dialog);
        List<EditText> fields=new ArrayList<>();fields(dialog.getWindow().getDecorView(),fields);assertEquals(1,fields.size());
        dialog.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void userDataHasSeparateDocumentScopeAndCancel()throws Exception{
        click(R.string.bk_preferences_export);
        Intent create=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_CREATE_DOCUMENT,create.getAction());assertEquals("LunaTV-preferences.lunabkp",create.getStringExtra(Intent.EXTRA_TITLE));
        result(5,Activity.RESULT_CANCELED,null);
        click(R.string.bk_preferences_restore);
        Intent open=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,open.getAction());
        result(6,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/preferences")));
        AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();List<EditText> fields=new ArrayList<>();fields(dialog.getWindow().getDecorView(),fields);assertEquals(1,fields.size());
        dialog.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void epgHasSeparateDocumentScopeAndCancel()throws Exception{
        click(R.string.bk_epg_export);
        Intent create=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_CREATE_DOCUMENT,create.getAction());assertEquals("LunaTV-epg.lunabkp",create.getStringExtra(Intent.EXTRA_TITLE));
        result(7,Activity.RESULT_CANCELED,null);
        click(R.string.bk_epg_restore);
        Intent open=Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,open.getAction());
        result(8,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/epg")));
        AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();List<EditText> fields=new ArrayList<>();fields(dialog.getWindow().getDecorView(),fields);assertEquals(1,fields.size());
        dialog.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void parentalBackupWithoutConfiguredPinDoesNotOpenDocumentPicker(){
        click(R.string.bk_parental_export);click(R.string.bk_parental_restore);
        assertNull(Shadows.shadowOf(activity).getNextStartedActivityForResult());
    }


    @Test public void unsolicitedAndWrongScopeResultsCannotOpenPasswordForm()throws Exception{
        Intent file=new Intent().setData(Uri.parse("content://synthetic-backups/import"));
        result(2,Activity.RESULT_OK,file);assertNull(ShadowAlertDialog.getLatestAlertDialog());
        click(R.string.bk_restore);assertNotNull(Shadows.shadowOf(activity).getNextStartedActivityForResult());
        click(R.string.bk_settings_restore);assertNull(Shadows.shadowOf(activity).getNextStartedActivityForResult());
        result(4,Activity.RESULT_OK,file);assertNull(ShadowAlertDialog.getLatestAlertDialog());
        result(2,Activity.RESULT_OK,file);AlertDialog current=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(current);assertTrue(current.isShowing());
        current.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();
        result(2,Activity.RESULT_OK,file);assertSame(current,ShadowAlertDialog.getLatestAlertDialog());assertFalse(current.isShowing());
    }
    @Test public void recreatedScreenAcceptsOutstandingPickerOnce()throws Exception{
        click(R.string.bk_settings_restore);assertNotNull(Shadows.shadowOf(activity).getNextStartedActivityForResult());
        screen.recreate();activity=screen.get();Shadows.shadowOf(Looper.getMainLooper()).idle();
        Intent file=new Intent().setData(Uri.parse("content://synthetic-backups/settings"));
        result(2,Activity.RESULT_OK,file);assertNull(ShadowAlertDialog.getLatestAlertDialog());
        result(4,Activity.RESULT_OK,file);AlertDialog current=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(current);assertTrue(current.isShowing());
        current.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();
        result(4,Activity.RESULT_OK,file);assertSame(current,ShadowAlertDialog.getLatestAlertDialog());assertFalse(current.isShowing());
    }
    @Test public void finishInvalidatesPasswordDialogBeforeAndroidStopsActivity()throws Exception{
        click(R.string.bk_restore);assertNotNull(Shadows.shadowOf(activity).getNextStartedActivityForResult());result(2,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/import")));
        AlertDialog old=ShadowAlertDialog.getLatestAlertDialog();List<EditText> inputs=new ArrayList<>();fields(old.getWindow().getDecorView(),inputs);inputs.get(0).setText("Backup-12345-pass");
        activity.finish();assertFalse(old.isShowing());Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals(0,inputs.get(0).length());
        inputs.get(0).setText("Backup-12345-pass");old.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Field task=BackupActivity.class.getDeclaredField("task");task.setAccessible(true);assertNull(task.get(activity));
        click(R.string.bk_restore);assertNull(Shadows.shadowOf(activity).getNextStartedActivityForResult());
    }
    @Test public void reloadResultSurvivesRecreationWithoutPersistingDocumentOrPassword()throws Exception{
        Field flag=BackupActivity.class.getDeclaredField("settingsRestored");flag.setAccessible(true);flag.setBoolean(activity,true);
        Method report=BackupActivity.class.getDeclaredMethod("reportResult");report.setAccessible(true);report.invoke(activity);
        screen.recreate();activity=screen.get();assertTrue(flag.getBoolean(activity));
        assertEquals(Activity.RESULT_OK,Shadows.shadowOf(activity).getResultCode());assertTrue(Shadows.shadowOf(activity).getResultIntent().getBooleanExtra("settings_restored",false));
        android.os.Bundle saved=new android.os.Bundle();Method save=BackupActivity.class.getDeclaredMethod("onSaveInstanceState",android.os.Bundle.class);save.setAccessible(true);save.invoke(activity,saved);
        assertTrue(saved.getBoolean("settings_restored"));assertEquals(0,saved.getInt("picker_request"));
    }
    @Test public void dismissedPasswordButtonCannotStartReadOrReplaceNewDialog()throws Exception{
        click(R.string.bk_restore);result(2,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/old")));
        AlertDialog old=ShadowAlertDialog.getLatestAlertDialog();Button button=old.getButton(AlertDialog.BUTTON_POSITIVE);
        List<EditText> oldFields=new ArrayList<>();fields(old.getWindow().getDecorView(),oldFields);
        old.cancel();Shadows.shadowOf(Looper.getMainLooper()).idle();
        click(R.string.bk_restore);result(2,Activity.RESULT_OK,new Intent().setData(Uri.parse("content://synthetic-backups/new")));
        AlertDialog fresh=ShadowAlertDialog.getLatestAlertDialog();assertNotSame(old,fresh);
        oldFields.get(0).setText("Backup-12345-pass");button.performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();
        Field task=BackupActivity.class.getDeclaredField("task");task.setAccessible(true);assertNull(task.get(activity));
        assertTrue(fresh.isShowing());assertSame(fresh,ShadowAlertDialog.getLatestAlertDialog());
        fresh.cancel();
    }
}
