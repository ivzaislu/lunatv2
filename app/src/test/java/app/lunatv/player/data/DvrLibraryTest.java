package app.lunatv.player.data;
import android.content.Context;
import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.datasource.*;
import app.lunatv.player.model.*;
import app.lunatv.player.recording.*;
import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class DvrLibraryTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static final long NOW=1700000000000L,END=NOW+2000;private static final String NAME="dvr-library-test.db";
    private ChannelDb db;private DvrService jobs;private DvrSettings settings;private DvrFiles files;private DvrLibrary library;private File root;private SourceConfiguration config;private String key;
    @Before public void setup()throws Exception{
        Context context=RuntimeEnvironment.getApplication();context.deleteDatabase(NAME);db=new ChannelDb(context,NAME,SecretCipherTest.testCipher());context.getSharedPreferences(NAME,0).edit().clear().commit();settings=new DvrSettings(context.getSharedPreferences(NAME,0));settings.setEnabled(true);jobs=db.dvr(settings);root=temp.newFolder();files=new DvrFiles(root,()->100000,()->0);library=new DvrLibrary(jobs,files);
        config=SourceConfiguration.defaults(new IptvSource("source",IptvSource.Type.M3U,"Demo","https://example.test/list",Collections.emptyMap()));db.install(config,new Playlist(Collections.singletonList(new Channel("Demo","https://example.test/live.ts","","","")),Collections.emptyList(),Collections.emptyMap()));key=db.channels(null,false,false).get(0).key;
    }
    @After public void cleanup(){db.close();RuntimeEnvironment.getApplication().deleteDatabase(NAME);}
    private DvrJob completed()throws Exception{
        DvrJob job=jobs.schedule(config,key,"Recorded",NOW,END,NOW);DvrService.Claim claim=jobs.claimNext(NOW);
        try(DvrFiles.Session session=files.lock()){DvrFiles.Session.Writer output=session.begin(job.id);output.append(DvrFilesTest.packets(2),0,376);output.publish();}
        jobs.progress(claim,376,NOW+1);assertTrue(jobs.complete(claim,END));return jobs.get(job.id);
    }
    @Test public void activeReaderSurvivesScreenCloseAndBlocksDeletionAcrossInstances()throws Exception{
        DvrJob job=completed();DvrLibrary.Open opened=library.open(job.id);DataSource source=opened.playback.factory().createDataSource();
        assertEquals(2,source.open(new DataSpec.Builder().setUri(opened.playback.uri()).setPosition(188).setLength(2).build()));
        assertThrows(DvrFiles.Busy.class,()->library.delete(job.id));opened.close();
        DvrLibrary other=new DvrLibrary(jobs,new DvrFiles(root,()->100000,()->0));assertThrows(DvrFiles.Busy.class,()->other.delete(job.id));
        byte[] bytes=new byte[4];assertEquals(2,source.read(bytes,0,4));assertEquals(0x47,bytes[0]);assertEquals(C.RESULT_END_OF_INPUT,source.read(bytes,0,4));source.close();
        assertTrue(library.delete(job.id));assertNull(jobs.get(job.id));assertFalse(new File(root,job.id+".ts").exists());
    }
    @Test public void localSourceRejectsForeignUrisAndPastFileRanges()throws Exception{
        DvrJob job=completed();try(DvrLibrary.Open opened=library.open(job.id)){
            DataSource source=opened.playback.factory().createDataSource();assertThrows(IOException.class,()->source.open(new DataSpec(Uri.parse("https://example.test/recording.ts"))));
            assertThrows(IOException.class,()->source.open(new DataSpec.Builder().setUri(opened.playback.uri()).setPosition(377).build()));assertEquals(376,source.open(new DataSpec(opened.playback.uri())));source.close();
        }
        assertTrue(library.delete(job.id));
    }
    @Test public void progressResumesWithoutSourceAndCascadesOnFileDeletion()throws Exception{
        DvrJob job=completed();assertTrue(jobs.savePlayback(job.id,1000,2000,false));settings.setResume(false);assertEquals(0,jobs.playback(job.id).positionMs);settings.setResume(true);assertEquals(1000,jobs.playback(job.id).positionMs);
        db.deleteSource(config.source.id);try(DvrLibrary.Open opened=library.open(job.id)){assertEquals(1000,opened.progress.positionMs);}
        jobs.savePlayback(job.id,2000,2000,true);assertEquals(0,jobs.playback(job.id).positionMs);assertTrue(jobs.playback(job.id).completed);
        assertTrue(library.delete(job.id));assertFalse(jobs.savePlayback(job.id,100,2000,false));assertEquals(0,jobs.playback(job.id).positionMs);
    }
    @Test public void partialAndScheduledJobsAreNotPlayableOrSilentlyDeleted()throws Exception{
        DvrJob job=jobs.schedule(config,key,"Planned",NOW,END,NOW);assertThrows(IOException.class,()->library.open(job.id));assertThrows(DvrFiles.Busy.class,()->library.delete(job.id));
        DvrService.Claim claim=jobs.claimNext(NOW);try(DvrFiles.Session session=files.lock()){session.begin(job.id).append(DvrFilesTest.packets(1),0,188);}jobs.fail(claim,DvrJob.Reason.NETWORK,NOW+1);
        assertThrows(IOException.class,()->library.open(job.id));assertTrue(library.delete(job.id));assertFalse(new File(root,job.id+".part").exists());
    }
    @Test public void missingFileDoesNotOpenAndMigrationKeepsReadyRecording()throws Exception{
        DvrJob job=completed();db.getWritableDatabase().execSQL("DROP TABLE dvr_progress");db.getWritableDatabase().setVersion(10);db.close();db=new ChannelDb(RuntimeEnvironment.getApplication(),NAME,SecretCipherTest.testCipher());jobs=db.dvr(settings);library=new DvrLibrary(jobs,files);
        assertEquals(11,db.getReadableDatabase().getVersion());try(DvrLibrary.Open opened=library.open(job.id)){assertEquals(0,opened.progress.positionMs);}
        assertTrue(new File(root,job.id+".ts").delete());assertThrows(IOException.class,()->library.open(job.id));assertEquals(DvrJob.State.FAILED,jobs.get(job.id).state);assertEquals(DvrJob.Reason.STORAGE,jobs.get(job.id).reason);assertTrue(library.delete(job.id));
    }
}
