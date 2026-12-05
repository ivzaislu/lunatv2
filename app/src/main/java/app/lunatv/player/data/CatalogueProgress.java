package app.lunatv.player.data;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Non-persistent, worker-scoped progress. No URLs, credentials or titles. */
public final class CatalogueProgress {
    public enum Stage { LIVE, MOVIE, SERIES, VPORTAL, SAVING }
    public static final class Update {
        public final Stage stage;
        public final int received,total;
        Update(Stage stage,int received,int total){this.stage=stage;this.received=received;this.total=total;}
    }
    private static final long INTERVAL=500_000_000L;
    private static final ThreadLocal<Scope> CURRENT=new ThreadLocal<>();
    private CatalogueProgress(){}
    public static Scope capture(Consumer<Update> listener){return capture(listener,System::nanoTime);}
    static Scope capture(Consumer<Update> listener,LongSupplier clock){
        Scope scope=new Scope(Objects.requireNonNull(listener),Objects.requireNonNull(clock),CURRENT.get());
        CURRENT.set(scope);return scope;
    }
    public static void publish(Stage stage,int received,int total){
        Scope scope=CURRENT.get();
        if(scope==null||Thread.currentThread().isInterrupted())return;
        scope.publish(new Update(Objects.requireNonNull(stage),Math.max(0,received),total<0?-1:total));
    }
    public static final class Scope implements AutoCloseable {
        private final Consumer<Update> listener;
        private final LongSupplier clock;
        private final Scope previous;
        private Stage last;
        private long lastTime;
        private boolean closed;
        private Scope(Consumer<Update> listener,LongSupplier clock,Scope previous){
            this.listener=listener;this.clock=clock;this.previous=previous;
        }
        private void publish(Update update){
            long now=clock.getAsLong();
            if(last==update.stage&&now-lastTime<INTERVAL)return;
            last=update.stage;lastTime=now;
            try{listener.accept(update);}catch(RuntimeException ignored){/* Reporting must not fail import. */}
        }
        @Override public void close(){
            if(closed)return;
            if(CURRENT.get()!=this)throw new IllegalStateException("Progress scope order");
            closed=true;if(previous==null)CURRENT.remove();else CURRENT.set(previous);
        }
    }
}
