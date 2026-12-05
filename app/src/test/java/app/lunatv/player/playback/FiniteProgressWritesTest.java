package app.lunatv.player.playback;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public class FiniteProgressWritesTest {
    private static final class Queue implements Executor {
        final List<Runnable> tasks=new ArrayList<>();
        public void execute(Runnable task){tasks.add(task);}
        void run(){tasks.remove(0).run();}
    }
    @Test public void newerAttemptCannotBeOverwrittenByDelayedOldActivity(){
        Queue old=new Queue(),fresh=new Queue();List<Integer> saved=new ArrayList<>();
        FiniteProgressWrites.enqueue(old,()->saved.add(1),"vod","a","MOVIE","","id");
        FiniteProgressWrites.enqueue(fresh,()->saved.add(2),"vod","a","MOVIE","","id");
        fresh.run();old.run();
        assertEquals(Arrays.asList(2),saved);
        FiniteProgressWrites.enqueue(old,()->saved.add(3),"vod","a","MOVIE","","id");old.run();
        assertEquals(Arrays.asList(2,3),saved);
    }
    @Test public void identitiesRemainIndependentIncludingArchiveBoundsAndSource(){
        Queue old=new Queue(),fresh=new Queue();List<Integer> saved=new ArrayList<>();
        FiniteProgressWrites.enqueue(old,()->saved.add(1),"vod","a","MOVIE","","id");
        FiniteProgressWrites.enqueue(fresh,()->saved.add(2),"vod","b","MOVIE","","id");
        FiniteProgressWrites.enqueue(old,()->saved.add(3),"archive","a","key","10","20");
        FiniteProgressWrites.enqueue(fresh,()->saved.add(4),"archive","a","key","20","30");
        FiniteProgressWrites.enqueue(old,()->saved.add(5),"dvr","id");
        FiniteProgressWrites.enqueue(fresh,()->saved.add(6),"vod","a","EPISODE","series","id");
        fresh.run();fresh.run();fresh.run();old.run();old.run();old.run();
        assertEquals(Arrays.asList(2,4,6,1,3,5),saved);
    }
    @Test public void alreadyRunningWriteFinishesBeforeNewerWrite()throws Exception{
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        ExecutorService old=Executors.newSingleThreadExecutor(),fresh=Executors.newSingleThreadExecutor();
        AtomicInteger position=new AtomicInteger();
        try{
            FiniteProgressWrites.enqueue(old,()->{entered.countDown();try{release.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}position.set(1);},"dvr","same");
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            FiniteProgressWrites.enqueue(fresh,()->position.set(2),"dvr","same");
            release.countDown();old.shutdown();fresh.shutdown();
            assertTrue(old.awaitTermination(5,TimeUnit.SECONDS));assertTrue(fresh.awaitTermination(5,TimeUnit.SECONDS));
            assertEquals(2,position.get());
        }finally{release.countDown();old.shutdownNow();fresh.shutdownNow();}
    }
    @Test public void failedNewerAttemptDoesNotReplayOldPositionAndLaneCanBeReused(){
        Queue old=new Queue(),fresh=new Queue();AtomicInteger position=new AtomicInteger();
        FiniteProgressWrites.enqueue(old,()->position.set(1),"archive","failure");
        FiniteProgressWrites.enqueue(fresh,()->{throw new IllegalStateException();},"archive","failure");
        fresh.run();old.run();assertEquals(0,position.get());
        FiniteProgressWrites.enqueue(Runnable::run,()->position.set(2),"archive","failure");
        assertEquals(2,position.get());
    }
    @Test public void rejectedSubmissionReleasesLane(){
        assertThrows(RejectedExecutionException.class,()->FiniteProgressWrites.enqueue(task->{throw new RejectedExecutionException();},()->{},"rejected"));
        AtomicInteger position=new AtomicInteger();
        FiniteProgressWrites.enqueue(Runnable::run,()->position.set(1),"rejected");assertEquals(1,position.get());
    }
}
