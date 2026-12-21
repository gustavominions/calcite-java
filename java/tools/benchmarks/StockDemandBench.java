package calcite.runtime;

import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Run the live chunk owner's stationary admission path with deterministic worker completions. */
public final class StockDemandBench {
    private static final SavedChunkTicks.Names NAMES = new SavedChunkTicks.Names() {
        public String name(int kind) { throw new IllegalStateException("test has no ticks"); }
        public int id(String name) { throw new IllegalStateException("test has no ticks"); }
    };
    private static final SavedChunkTicks.Queues TICKS = new SavedChunkTicks.Queues(List.of(), List.of());
    private static final ChunkPacket.Light LIGHT = ChunkPacket.Light.fromLayers(List.of(), List.of());
    private static volatile long sink;

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "ready";
        boolean snapshot = mode.equals("snapshot"), ready = mode.equals("ready");
        int side = args.length > 1 ? Integer.parseInt(args[1]) : 16;
        var storage = new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos at) {
                return Optional.of(new FreshStockLighting.Full(new ChunkPacket(at, List.of(), new byte[0], List.of(), LIGHT), TICKS));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at, FreshStockLighting.Generated generated,
                                                                   AtomicBoolean permitted) {
                throw new IllegalStateException("test loads saved chunks");
            }
        };
        try (var level = new TicketedStockLevel(8, 8, storage, p -> { throw new AssertionError(p); },
                new Inline(), false, new SavedChunkTicks(NAMES, NAMES), () -> 0L)) {
            var tickets = new ArrayList<TicketSavedData.Restored>();
            for (int x = 0; x < side; x++) for (int z = 0; z < side; z++)
                tickets.add(new TicketSavedData.Restored(new ChunkPos(x - side / 2, z - side / 2), new Ticket(Type.PREGEN, 33)));
            level.restoreTickets(tickets);
            var full = level.fullDemand();
            if (full.size() != side*side) throw new AssertionError(full.size());
            var queue = new PlayerChunkWorkQueue(level);
            if (ready) for (var at : full) {
                if (!level.startWork(at, true) || level.startWork(at, false) || !level.available(at)) throw new AssertionError(at);
            }
            long digest = 0;
            int reps = ready ? 64 : 1024;
            for (int round = 0; round < 16; round++) {
                long start = System.nanoTime();
                for (int trial = 0; trial < reps; trial++) {
                    if (snapshot) {
                        var actual = level.fullDemand();
                        digest = 31 * digest + actual.get(trial % actual.size()).pack();
                    } else {
                        var actual = queue.advance(ready ? 8 : 0, (p, e) -> { throw new java.io.UncheckedIOException(e); });
                        if (actual.size() != (ready ? full.size() : 0)) throw new AssertionError(actual.size());
                        digest = 31 * digest + (actual.isEmpty() ? 0 : actual.iterator().next().pack());
                    }
                }
                long elapsed = System.nanoTime() - start;
                sink = digest;
                if (round >= 8) System.out.println(elapsed / (double)reps);
            }
            System.out.println("digest " + sink);
        }
    }
    private static final class Inline extends AbstractExecutorService {
        public void execute(Runnable r) { r.run(); }
        public void shutdown() {}
        public List<Runnable> shutdownNow() { return List.of(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return true; }
        public boolean awaitTermination(long time, TimeUnit unit) { return true; }
    }
}
