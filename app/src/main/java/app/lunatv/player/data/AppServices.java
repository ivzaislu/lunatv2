package app.lunatv.player.data;

import android.content.Context;
import java.io.File;

/** One process-owned database, credential/session registry and EPG facade.
 * Activity workers never close the shared database under in-flight provider requests.
 */
public final class AppServices {
    private static AppServices instance;
    public final ChannelDb database;
    public final ParentalService parental;
    public final app.lunatv.player.ui.ParentalAccess parentalAccess;
    public final SourceService sources;
    public final SourceBackupService backups;
    public final SettingsBackupService settingsBackups;
    public final PreferenceBackupService preferenceBackups;
    public final EpgBackupService epgBackups;
    public final ParentalBackupService parentalBackups;
    public final EpgCoordinator guide;
    public final EpgSettings epgSettings;
    public final HistoryService history;
    public final AppearanceSettings appearance;
    public final RemoteSettings remote;
    public final VodService vod;
    public final CatchupService catchup;
    public final CatchupSettings catchupSettings;
    public final TimeshiftSettings timeshiftSettings;
    public final app.lunatv.player.playback.TimeshiftService timeshift;
    public final DvrSettings dvrSettings;
    public final DvrService dvr;
    public final app.lunatv.player.recording.DvrFiles dvrFiles;
    public final app.lunatv.player.recording.DvrRecorder dvrRecorder;
    public final app.lunatv.player.recording.DvrLibrary recordings;
    public final app.lunatv.player.recording.DvrAlarmScheduler dvrScheduler;
    public final ReminderSettings reminderSettings;
    public final ReminderService reminders;
    public final app.lunatv.player.reminders.ReminderScheduler reminderScheduler;
    public final MultiviewSettings multiviewSettings;
    public final MultiviewService multiview;
    private AppServices(Context app){
        database=new ChannelDb(app);
        parental=database.parental(app.getSharedPreferences("parental",Context.MODE_PRIVATE));
        database.additionalProtectedData(parental::required);
        parentalAccess=new app.lunatv.player.ui.ParentalAccess((android.app.Application)app,parental);
        parentalAccess.execute(parental::initialize);
        dvrSettings=new DvrSettings(app.getSharedPreferences("dvr",Context.MODE_PRIVATE));
        dvr=database.dvr(dvrSettings);
        timeshiftSettings=new TimeshiftSettings(app.getSharedPreferences("timeshift",Context.MODE_PRIVATE));
        android.os.Handler callbacks=new android.os.Handler(android.os.Looper.getMainLooper());
        timeshift=new app.lunatv.player.playback.TimeshiftService(new File(app.getCacheDir(),"timeshift"),task->callbacks.post(task));
        sources=new SourceService(database);
        backups=new SourceBackupService(database);
        settingsBackups=new SettingsBackupService(app);
        preferenceBackups=new PreferenceBackupService(database);
        epgBackups=new EpgBackupService(database);
        parentalBackups=new ParentalBackupService(database,parental);
        multiviewSettings=new MultiviewSettings(app.getSharedPreferences("multiview",Context.MODE_PRIVATE));
        multiview=new MultiviewService(database,sources,multiviewSettings);
        dvrFiles=new app.lunatv.player.recording.DvrFiles(new File(app.getFilesDir(),"recordings"),dvrSettings::bytesLimit,dvrSettings::freeReserveBytes);
        dvrRecorder=new app.lunatv.player.recording.DvrRecorder(dvr,sources,dvrFiles);
        recordings=new app.lunatv.player.recording.DvrLibrary(dvr,dvrFiles);
        dvrScheduler=new app.lunatv.player.recording.DvrAlarmScheduler(app,dvr);
        dvrSettings.onEnabledChanged(dvrScheduler::enabledChanged);
        reminderSettings=new ReminderSettings(app.getSharedPreferences("reminders",Context.MODE_PRIVATE));
        reminders=database.reminders(reminderSettings);
        reminderScheduler=new app.lunatv.player.reminders.ReminderScheduler(app,reminders);
        reminderSettings.onEnabledChanged(enabled->reminderScheduler.enabledChanged(enabled,reminderSettings.revision()));
        database.onDvrChanged(()->{dvrScheduler.refresh();reminderScheduler.refresh();});
        vod=new VodService(database,sources);
        catchupSettings=new CatchupSettings(app.getSharedPreferences("catchup",Context.MODE_PRIVATE));
        catchup=new CatchupService(database,catchupSettings,sources);
        guide=new EpgCoordinator(database.epg(),new File(app.getCacheDir(),"epg-sync"));
        epgSettings=new EpgSettings(app.getSharedPreferences("epg",Context.MODE_PRIVATE));
        history=new HistoryService(database.history(),app.getSharedPreferences("history",Context.MODE_PRIVATE));
        appearance=new AppearanceSettings(app.getSharedPreferences("appearance",Context.MODE_PRIVATE));
        remote=new RemoteSettings(app.getSharedPreferences("remote",Context.MODE_PRIVATE));
    }
    public static synchronized AppServices get(Context context){
        if(instance==null)instance=new AppServices(context.getApplicationContext());
        return instance;
    }
}
