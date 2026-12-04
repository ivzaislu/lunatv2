package app.lunatv.player.recording;
import androidx.media3.common.util.UnstableApi;
import app.lunatv.player.data.*;
import app.lunatv.player.model.DvrJob;
import java.io.*;
/** Shared library operations for TV and future frontends. Blocking, call on a worker. */
@UnstableApi
public final class DvrLibrary {
    public static final class Open implements Closeable {
        public final DvrJob job;public final DvrPlayback playback;public final DvrService.Progress progress;
        private Open(DvrJob job,DvrPlayback playback,DvrService.Progress progress){this.job=job;this.playback=playback;this.progress=progress;}
        public void close(){playback.close();}
    }
    private final DvrService jobs;private final DvrFiles files;
    public DvrLibrary(DvrService jobs,DvrFiles files){this.jobs=jobs;this.files=files;}
    public Open open(String id)throws IOException{
        DvrJob job=jobs.get(id);if(job==null||job.state!=DvrJob.State.COMPLETED)throw new IOException("Recording not ready");
        DvrFiles.ReadLease lease;
        try{lease=files.openCompleted(job);}catch(IOException unavailable){
            // An externally missing/damaged completed file must not stay playable until another recording starts.
            try(DvrFiles.Session session=files.lock()){jobs.reconcileFile(id,session.bytes(id),session.ready(job),System.currentTimeMillis());}catch(IOException busyOrUnavailable){unavailable.addSuppressed(busyOrUnavailable);}
            throw unavailable;
        }
        try{return new Open(job,new DvrPlayback(id,lease),jobs.playback(id));}catch(RuntimeException failure){lease.close();throw failure;}
    }
    public boolean delete(String id)throws IOException{
        try(DvrFiles.Session session=files.lock()){
            DvrJob job=jobs.get(id);if(job==null)return false;if(!job.terminal())throw new DvrFiles.Busy();
            try{session.delete(id);}catch(IOException failure){jobs.reconcileFile(id,session.bytes(id),session.ready(job),System.currentTimeMillis());throw failure;}
            return jobs.removeTerminal(id);
        }
    }
}
