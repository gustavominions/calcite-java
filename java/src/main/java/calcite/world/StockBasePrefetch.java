package calcite.world;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/** Detached prefetch of pure stock Overworld noise. The supplied executor must have the
 * helper slots already reserved independently of the calling worker, until close drains.
 * Does not run climate resolvers, modify admission, touch storage or own the executor. */
final class StockBasePrefetch implements AutoCloseable {
    /** Single-use ownership transfer from a worker's completed future to surface generation. */
    static final class Body {
        private final long seed;
        private final ChunkPos position;
        private final NoiseTerrain.Level level;
        private NoiseTerrain.Chunk chunk;

        private Body(long seed, ChunkPos position, NoiseTerrain.Level level, NoiseTerrain.Chunk chunk) {
            this.seed=seed; this.position=position; this.level=level; this.chunk=chunk;
        }

        NoiseTerrain.Chunk take(String setting,long seed,int x,int z,NoiseTerrain.Level level) {
            if(!setting.equals("minecraft:overworld")||this.seed!=seed||position.x()!=x||position.z()!=z
                    ||!this.level.equals(level)||chunk==null)throw new IllegalArgumentException("foreign or consumed base body");
            var result=chunk;
            chunk=null;
            return result;
        }
    }

    private static final class Slot { NoiseTerrain kernel; }
    private record Job(ChunkPos position,Slot slot,Future<Body> work) {}
    record Stats(int submitted,int taken,int failed,int drained,int peakPending) {}
    private final long seed;
    private final NoiseTerrain.Level level;
    private final ExecutorService executor;
    private final Iterator<ChunkPos> plan;
    private final ArrayDeque<Job> pending=new ArrayDeque<>();
    private int submitted,taken,failed,drained,peakPending;
    private boolean closed;

    StockBasePrefetch(long seed,NoiseTerrain.Level level,List<ChunkPos> order,
                      ExecutorService executor,int slots) {
        if(slots<1||slots>3)throw new IllegalArgumentException("expected 1..3 independent reserved helper slots");
        this.seed=seed;this.level=Objects.requireNonNull(level);
        this.executor=Objects.requireNonNull(executor);plan=List.copyOf(order).iterator();
        try {
            for(int i=0;i<slots;i++)submit(new Slot());
        } catch(RuntimeException|Error error) {
            close();
            throw error;
        }
    }

    private void submit(Slot slot) {
        if(!plan.hasNext())return;
        var at=plan.next();
        var task=executor.submit(()->{
            // Slot is offered again only after the owner joins this task. No two tasks use
            // its terrain graph concurrently; each chunk also gets its own context/aquifer.
            if(slot.kernel==null)slot.kernel=new NoiseTerrain("minecraft:overworld",seed);
            return new Body(seed,at,level,slot.kernel.chunk(at.x(),at.z(),level));
        });
        pending.addLast(new Job(at,slot,task));
        submitted++;
        peakPending=Math.max(peakPending,pending.size());
    }

    /** Consume the next planned pure body. A speculative failure is not a generation
     * failure: return null so the owner executes the untouched original noise seam, only
     * if its exact history actually requires that body. Never advance a resolver here. */
    Body take(ChunkPos pos) {
        var job=pending.peekFirst();
        if(closed||job==null||!job.position().equals(pos))
            throw new IllegalStateException("out of order base prefetch");
        Body body;
        try {
            body=job.work().get();
        } catch(InterruptedException stop) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted base prefetch",stop);
        } catch(ExecutionException|java.util.concurrent.CancellationException failure) {
            failed++;
            body=null;
        }
        pending.removeFirst();
        taken++;
        submit(job.slot());
        return body;
    }

    Stats stats(){return new Stats(submitted,taken,failed,drained,peakPending);}

    @Override public void close() {
        if(closed)return;
        closed=true;
        // A Future.cancel(true) is not a guarantee of stopped numerical work.
        // Never let helper activity outlive its reservation: join every submitted job.
        boolean interrupted=false;
        while(!pending.isEmpty()) {
            var future=pending.removeFirst().work();
            while(true)try {future.get();break;}
            catch(InterruptedException stop){interrupted=true;}
            catch(ExecutionException|java.util.concurrent.CancellationException failure){break;}
            drained++;
        }
        if(interrupted)Thread.currentThread().interrupt();
    }
}
