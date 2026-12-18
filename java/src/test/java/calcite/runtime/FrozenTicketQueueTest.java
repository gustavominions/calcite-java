package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkDistanceManager.EntityReadiness;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Tick;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class FrozenTicketQueueTest {
    private static final ChunkPos CENTER = new ChunkPos(0, 0), PROBE = new ChunkPos(64, 0);

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static final class Owner implements TickLoop.Phases {
        private final TickRate rate = new TickRate();
        private final ChunkDistanceManager graph = new ChunkDistanceManager();
        private final ScheduledBlockTicks blocks = new ScheduledBlockTicks(), fluids = new ScheduledBlockTicks();
        private final List<String> trace = new ArrayList<>();
        private TickLoop loop;
        private Thread thread;
        private long time = 50;
        private int attempt;

        Owner() {
            eq(graph.addTicket(PROBE.pack(), new Ticket(Type.UNKNOWN, 44)), true);
            settle(graph.update());
            rate.setFrozen(true);
        }

        private String state() {
            var holder = graph.holder(CENTER.pack());
            return holder == null ? "absent" : holder.readiness().name().toLowerCase(Locale.ROOT);
        }

        private long ttl() {
            var tickets = graph.ticketsAt(PROBE.pack());
            return tickets.isEmpty() ? -1 : tickets.getFirst().ticksLeft();
        }

        private void settle(boolean changed) {
            for (int round = 0; round < 64; round++) {
                int tasks = 0;
                while (graph.dispatch()) {
                    if (++tasks > 64) throw new AssertionError("fixture dispatcher did not settle");
                    changed = true;
                }
                if (graph.main()) changed = true;
                if (!changed) {
                    graph.promote();
                    return;
                }
                changed = graph.update();
            }
            throw new AssertionError("fixture distance did not settle");
        }

        private void row(String text) {
            eq(Thread.currentThread(), thread);
            trace.add(text);
        }

        @Override public boolean packets(long now) {
            if (++attempt == 1) thread = Thread.currentThread();
            if (attempt > 5) throw new AssertionError("owner did not stop");
            eq(now, rate.nanos() * attempt);
            if (attempt == 3) rate.setFrozen(false);
            return true;
        }

        @Override public void global(long now) {}

        @Override public void world(long now) {
            boolean runs = rate.runs();
            if (runs) time++;
            row("work " + attempt + " " + runs + " " + time + " " + state() + " " + ttl());
            if (runs) collect();
            row("queued " + attempt + " " + blocks.count() + " " + fluids.count());

            if (attempt == 1) eq(graph.addTicket(CENTER.pack(), new Ticket(Type.FORCED, 31)), true);
            settle(graph.beginTicketPass(runs, ignored -> true));

            if (attempt == 1) {
                blocks.register(CENTER);
                fluids.register(CENTER);
                eq(blocks.schedule(new Tick(3, new BlockPos(3, 64, 0), time + 1, 0, 0)), true);
                eq(fluids.schedule(new Tick(5, new BlockPos(5, 64, 0), time + 1, 0, 0)), true);
            }
            if (attempt == 3) eq(graph.markEntityReady(CENTER.pack(), true), true);
            row("settled " + attempt + " " + state() + " " + graph.loadingLevel(CENTER.pack()) + " "
                    + graph.simulationLevel(CENTER.pack()) + " " + ttl() + " " + graph.loadingLevel(PROBE.pack()));
        }

        private void collect() {
            var holder = graph.holder(CENTER.pack());
            boolean eligible = holder != null && holder.readiness() == EntityReadiness.READY
                    && graph.simulationLevel(CENTER.pack()) <= ChunkDistanceManager.BLOCK_LEVEL && blocks.loaded(CENTER);
            Set<ChunkPos> ticking = eligible ? Set.of(CENTER) : Set.of();
            for (var item : blocks.collect(time, 65_536, ticking)) {
                var tick = item.tick();
                row("block " + attempt + " " + time + " " + tick.kind() + " " + tick.trigger());
            }
            for (var item : fluids.collect(time, 65_536, ticking)) {
                var tick = item.tick();
                row("fluid " + attempt + " " + time + " " + tick.kind() + " " + tick.trigger());
            }
        }

        @Override public void barrier() {}
        @Override public void finish(long now) { if (attempt == 5) loop.requestStop(); }

        String run() throws InterruptedException {
            long[] nano = {0};
            loop = new TickLoop(rate, this, warning -> { throw new AssertionError(warning); },
                    () -> nano[0], duration -> nano[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("complete " + running.completedTicks() + " " + time);
            }
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run();
        try (var fixture = Objects.requireNonNull(FrozenTicketQueueTest.class.getResourceAsStream("frozen-ticket-queue-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
    }
}
