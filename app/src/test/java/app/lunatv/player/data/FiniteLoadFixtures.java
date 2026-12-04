package app.lunatv.player.data;
import android.content.Context;
import app.lunatv.player.model.*;
import app.lunatv.player.recording.*;
import java.io.*;
import java.util.*;
/** Synthetic metadata and tiny TS recording; tests stop at PIN, never decode or contact a provider. */
public final class FiniteLoadFixtures implements AutoCloseable {
    private static final long NOW=1700000000000L,END=NOW+2000;
    public final ChannelDb db;public final VodService vod;public final CatchupService catchup;public final DvrService jobs;public final DvrLibrary library;public final DvrFiles files;public final SourceConfiguration config;public final String key,recording;
    public FiniteLoadFixtures(Context context,File directory)throws Exception{db=VodUiFixtures.open(context);vod=new VodService(db);config=SourceConfiguration.defaults(new IptvSource("finite",IptvSource.Type.M3U,"Finite","https://invalid.example/list",Collections.emptyMap()));Channel channel=new Channel("Archive","https://invalid.example/live.ts","","","","","","default","/archive/{utc}-{duration}.ts",7,Collections.emptyMap(),Collections.emptyMap());db.install(config,new Playlist(Collections.singletonList(channel),Collections.emptyList(),Collections.emptyMap()));key=db.channels("finite",false,false).get(0).key;catchup=new CatchupService(db);context.getSharedPreferences("finite-fixture-dvr",0).edit().clear().commit();DvrSettings settings=new DvrSettings(context.getSharedPreferences("finite-fixture-dvr",0));settings.setEnabled(true);jobs=db.dvr(settings);files=new DvrFiles(directory,()->100000,()->0);library=new DvrLibrary(jobs,files);recording=jobs.schedule(config,key,"Recorded",NOW,END,NOW).id;}
    public void completeRecording()throws Exception{DvrService.Claim claim=jobs.claimNext(NOW);if(claim==null)throw new AssertionError();byte[] packets=new byte[376];packets[0]=0x47;packets[188]=0x47;try(DvrFiles.Session session=files.lock()){DvrFiles.Session.Writer output=session.begin(recording);output.append(packets,0,packets.length);output.publish();}jobs.progress(claim,packets.length,NOW+1);if(!jobs.complete(claim,END))throw new AssertionError();jobs.savePlayback(recording,6000,10000,false);}
    public void close(){db.close();}
}
