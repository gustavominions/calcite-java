import calcite.wire.TcpFrameCodec;
import calcite.world.*;
import com.sun.management.ThreadMXBean;
import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import jdk.jfr.Event;
import jdk.jfr.Name;

/** Profiles independent owners running the real stock chunk component pipeline. */
public final class ProductionProfileBench {
    @Name("calcite.ProfileWindow")
    static class Window extends Event {}

    record Result(long cpu, long allocated, long blockedMs, long waitedMs, long[] phases, byte[][] packets) {}

    static long gcCount() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(x -> Math.max(0, x.getCollectionCount())).sum();
    }

    static long gcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(x -> Math.max(0, x.getCollectionTime())).sum();
    }

    static byte[] generate(StockWorldGeneration generator, SavedChunkTicks ticks, int worker, int round,
                           long[] phases, int offset) throws Exception {
        // These two stock centers complete the production pipeline on the pinned assets.
        // Each worker owns its generator. Further rounds intentionally revisit the centers.
        boolean second = ((worker & 1) == 0) ^ ((round & 1) != 0);
        var pos = second ? new ChunkPos(-3, 5) : new ChunkPos(0, 0);
        long start = System.nanoTime();
        var cohort = generator.begin(pos);
        while (cohort.advance()) {}
        var decorated = cohort.take().orElseThrow();
        long generated = System.nanoTime();
        var full = FreshStockLighting.finish(pos, decorated, generator.sky(), ticks, 0);
        long lit = System.nanoTime();
        byte[] packet = full.full().packet().encode();
        var frame = new ByteArrayOutputStream();
        new TcpFrameCodec(256).write(frame, packet);
        long encoded = System.nanoTime();
        if (phases != null) {
            phases[offset] = generated - start;
            phases[offset + 1] = lit - generated;
            phases[offset + 2] = encoded - lit;
        }
        return packet;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 8 && args.length != 9) throw new IllegalArgumentException(
                "workers chunks-per-worker warmup surface carvers features structures bundle [shared]");
        int workers = Integer.parseInt(args[0]), chunks = Integer.parseInt(args[1]);
        int warmup = Integer.parseInt(args[2]);
        if (workers < 1 || workers > 16 || chunks < 1 || warmup < 0) throw new IllegalArgumentException();
        boolean shared = args.length == 9 && args[8].equals("shared");
        if (args.length == 9 && !shared) throw new IllegalArgumentException("expected shared");
        Path bundle = Path.of(args[7]);
        var structures = new StockWorldGeneration.Structures(StructureAssets.open(Path.of(args[6]), bundle),
                JigsawPools.openStock(bundle), StockStructureTemplates.open(bundle));
        var surface = SurfaceAssets.open(Path.of(args[3]));
        var carvers = CarverAssets.open(Path.of(args[4]));
        var generators = new StockWorldGeneration[workers];
        var tickCodecs = new SavedChunkTicks[workers];
        for (int i = 0; i < workers; i++) {
            generators[i] = shared && i > 0 ? generators[0] : StockWorldGeneration.open(StockChunkPipelineBench.settings("noise"),
                    "minecraft:overworld", surface, carvers, Path.of(args[5]), structures);
            tickCodecs[i] = StockChunkPipelineBench.tickCodec();
        }
        var bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemorySupported() || !bean.isThreadCpuTimeSupported())
            throw new IllegalStateException("thread allocation and CPU counters required");
        bean.setThreadAllocatedMemoryEnabled(true);
        bean.setThreadCpuTimeEnabled(true);
        if (bean.isThreadContentionMonitoringSupported()) bean.setThreadContentionMonitoringEnabled(true);
        var ready = new CountDownLatch(workers);
        var start = new CountDownLatch(1);
        var threadId = new java.util.concurrent.atomic.AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(workers, task ->
                new Thread(task, "profile-worker-" + threadId.getAndIncrement()))) {
            var futures = new ArrayList<java.util.concurrent.Future<Result>>();
            for (int i = 0; i < workers; i++) {
                final int owner = i;
                futures.add(pool.submit(() -> {
                    try {
                        for (int r = 0; r < warmup; r++) generate(generators[owner], tickCodecs[owner], owner, -r-1, null, 0);
                    } finally { ready.countDown(); }
                    start.await();
                    long id = Thread.currentThread().threadId();
                    var before = bean.getThreadInfo(id);
                    long cpu = bean.getCurrentThreadCpuTime(), allocated = bean.getCurrentThreadAllocatedBytes();
                    long[] times = new long[chunks * 3];
                    byte[][] packets = new byte[chunks][];
                    for (int r = 0; r < chunks; r++)
                        packets[r] = generate(generators[owner], tickCodecs[owner], owner, r, times, r*3);
                    allocated = bean.getCurrentThreadAllocatedBytes() - allocated;
                    cpu = bean.getCurrentThreadCpuTime() - cpu;
                    var after = bean.getThreadInfo(id);
                    return new Result(cpu, allocated, after.getBlockedTime()-before.getBlockedTime(),
                            after.getWaitedTime()-before.getWaitedTime(),
                            times, packets);
                }));
            }
            ready.await();
            long gc0 = gcCount(), gcMs0 = gcMillis();
            var window = new Window();
            window.begin();
            long t0 = System.nanoTime();
            start.countDown();
            var results = new ArrayList<Result>();
            for (var future : futures) results.add(future.get());
            long elapsed = System.nanoTime() - t0;
            window.end(); window.commit();
            long cpu = 0, bytes = 0, blocked = 0, waited = 0, generation = 0, lighting = 0, encoding = 0;
            var latency = new ArrayList<Long>();
            var sha = MessageDigest.getInstance("SHA-256");
            for (var result : results) {
                cpu += result.cpu(); bytes += result.allocated(); blocked += result.blockedMs(); waited += result.waitedMs();
                for (int r = 0; r < chunks; r++) {
                    long[] phase = result.phases();
                    generation += phase[r*3]; lighting += phase[r*3+1]; encoding += phase[r*3+2];
                    latency.add(phase[r*3] + phase[r*3+1] + phase[r*3+2]);
                    sha.update(StockChunkPipelineBench.canonicalPacket(result.packets()[r]));
                }
            }
            latency.sort(Long::compare);
            int n = latency.size();
            System.out.printf(Locale.ROOT, "workers=%d chunks=%d wall_s=%.3f chunks_s=%.3f cpu_s=%.3f " +
                    "allocated_MB=%.2f allocation_MB_s=%.2f blocked_ms=%d waited_ms=%d " +
                    "gc_count=%d gc_ms=%d chunk_p50_ms=%.3f chunk_p95_ms=%.3f " +
                    "generation_ms=%.3f lighting_ms=%.3f encoding_ms=%.3f witness=%s%n",
                    workers, n, elapsed/1e9, n/(elapsed/1e9), cpu/1e9, bytes/1e6, bytes/1e6/(elapsed/1e9),
                    blocked, waited, gcCount()-gc0, gcMillis()-gcMs0, latency.get((n-1)/2)/1e6,
                    latency.get((int)Math.ceil(n*.95)-1)/1e6, generation/1e6, lighting/1e6, encoding/1e6,
                    HexFormat.of().formatHex(sha.digest()));
        }
    }
}
