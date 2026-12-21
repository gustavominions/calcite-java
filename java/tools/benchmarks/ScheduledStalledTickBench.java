import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.HashSet;

/** Head at every chunk is ready by time, but readiness changes for only one chunk every 32 drains. */
public final class ScheduledStalledTickBench {
    private static volatile long sink;
    public static void main(String[] args) {
        int chunks = 1024, drains = 1024;
        for (int round = 0; round < 16; round++) {
            var q = new ScheduledBlockTicks();
            var cs = new ChunkPos[chunks];
            var ready = new HashSet<ChunkPos>();
            for (int i=0;i<chunks;i++) {
                cs[i] = new ChunkPos((i & 31) - 16,(i >> 5) - 16);
                q.register(cs[i]);
                q.schedule(new Tick(1, new BlockPos(cs[i].x()*16, 64, cs[i].z()*16), -5, 0, i));
            }
            if (!q.collect(0, 128, ready, true).isEmpty()) throw new AssertionError();
            long digest = 0; int fired = 0;
            long start = System.nanoTime();
            for (int i=0; i<drains; i++) {
                if ((i & 31) == 0) {
                    var c = cs[(i >> 5) * 17];
                    ready.add(c); q.wakeStalled(c);
                }
                var ticks = q.collect(i, 128, ready, false);
                fired += ticks.size();
                for (var tick : ticks) digest = digest * 31 + tick.tick().order();
            }
            long elapsed = System.nanoTime()-start;
            if (fired != 32 || q.count() != chunks-fired) throw new AssertionError();
            sink = digest;
            if (round>=6) System.out.println(elapsed/(double)drains);
        }
        System.out.println("digest " + sink);
    }
}
