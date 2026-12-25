package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.Locale;

/** Offline stage-boundary probe. Compile only in benchmark overlay; never installed live.
 *  Each entry/exit attributes exclusive current-thread CPU and elapsed nanoseconds
 *  to its active stage, including nested resolver calls without double-counting. */
final class SealedBenchStages {
    enum Stage { OTHER, TERRAIN, SURFACE_BIOME_VERIFY, NOISE_BASE, CARVER_MASK, CARVED_FLUID_PREP,
                SURFACE_MATERIAL, SURFACE_QUART_QUERY, DECORATION, QUART_RESOLVE, HISTORY_REPLAY,
                PREFIX_SNAPSHOT, LIGHTING_FINISH, FALLBACK_GENERATE, PUBLICATION_CALLBACK }
    private static final java.lang.management.ThreadMXBean CPU=ManagementFactory.getThreadMXBean();
    private static final Stage[] STAGES=Stage.values();
    private static final ThreadLocal<Profile> CURRENT=new ThreadLocal<>();
    private static final class Profile {
        final Stage[] stack=new Stage[16];
        final long[] wall=new long[STAGES.length],cpu=new long[STAGES.length],calls=new long[STAGES.length];
        int depth;
        long lastWall,lastCpu;
        Profile(){stack[0]=Stage.OTHER;lastWall=System.nanoTime();lastCpu=CPU.getCurrentThreadCpuTime();}
        void sample() {
            long time=System.nanoTime(), spent=CPU.getCurrentThreadCpuTime();
            int i=stack[depth].ordinal();
            wall[i]+=time-lastWall;cpu[i]+=spent-lastCpu;lastWall=time;lastCpu=spent;
        }
    }
    static void begin() {
        if(!CPU.isCurrentThreadCpuTimeSupported()||!CPU.isThreadCpuTimeEnabled()||CURRENT.get()!=null)
            throw new IllegalStateException("stage profile requires an independent CPU-timed worker");
        CURRENT.set(new Profile());
    }
    static void enter(Stage stage) {
        var p=CURRENT.get();if(p==null)return;
        p.sample();p.stack[++p.depth]=stage;p.calls[stage.ordinal()]++;
    }
    static void exit() {
        var p=CURRENT.get();if(p==null)return;
        if(p.depth==0)throw new IllegalStateException("unmatched stage exit");
        p.sample();p.depth--;
    }
    static void report(String description) {
        var p=CURRENT.get();if(p==null||p.depth!=0)throw new IllegalStateException("imbalanced stage profile");
        p.sample();CURRENT.remove();
        long wall=0,cpu=0;for(int i=0;i<p.wall.length;i++){wall+=p.wall[i];cpu+=p.cpu[i];}
        System.out.printf(Locale.ROOT,"STAGES %s wall_ms=%.3f worker_cpu_ms=%.3f%n",description,wall/1e6,cpu/1e6);
        for(var s:STAGES) {
            int i=s.ordinal();
            System.out.printf(Locale.ROOT,"STAGE name=%s calls=%d wall_ms=%.3f worker_cpu_ms=%.3f cpu_pct=%.2f%n",
                    s,p.calls[i],p.wall[i]/1e6,p.cpu[i]/1e6,100.0*p.cpu[i]/cpu);
        }
    }
}
