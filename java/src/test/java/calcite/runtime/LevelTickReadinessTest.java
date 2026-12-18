package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.LevelTickReadiness;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.game.ScheduledBlockTicks.Saved;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class LevelTickReadinessTest {
    private static final ChunkPos RANGE = new ChunkPos(0, 0), ENTITIES = new ChunkPos(1, 0), BODY = new ChunkPos(2, 0);

    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    private static String epochs(LevelTickReadiness readiness) {
        var state = readiness.epochs();
        return state.level() + ":" + state.blocks() + ":" + state.fluids();
    }

    private static String labels(List<Owned> work) {
        var rows = work.stream().map(t -> t.chunk().x() + ":" + t.tick().trigger()).toList();
        return rows.isEmpty() ? "-" : String.join(",", rows);
    }

    private static ScheduledBlockTicks queue(int kind) {
        var queue = new ScheduledBlockTicks();
        for (var chunk : List.of(RANGE, ENTITIES, BODY)) {
            queue.register(chunk, List.of(new Saved(kind, new BlockPos(chunk.x() * 16, 64, 0), 1, 0)));
            queue.unpack(chunk, 40);
        }
        return queue;
    }

    private static final class Owner implements WholeRegions.Work<LevelTickReadiness> {
        final TickRate rate = new TickRate();
        final LevelTickReadiness readiness = new LevelTickReadiness(queue(1), queue(2), true);
        final WholeRegions<LevelTickReadiness> whole = new WholeRegions<>(readiness, this);
        final List<String> trace = new ArrayList<>();
        TickLoop loop;
        long time = 40;
        int attempt;

        Owner() {
            rate.setFrozen(true);
            eq(rate.step(1), true);
            readiness.simulationLevel(RANGE, 33);
            readiness.bodyPromoted(RANGE);
            readiness.entitiesLoaded(RANGE, true);
            readiness.simulationLevel(ENTITIES, 32);
            readiness.bodyPromoted(ENTITIES);
            readiness.simulationLevel(BODY, 32);
            readiness.entitiesLoaded(BODY, true);
            readiness.applyDistanceWakes();
        }

        @Override public boolean packets(LevelTickReadiness live, long now) {
            if (++attempt > 5) throw new AssertionError("owner did not stop");
            boolean ready = attempt > 1;
            trace.add("gate " + attempt + " " + ready + " " + time + " " + epochs(live));
            if (attempt == 4) rate.setFrozen(false);
            return ready;
        }

        @Override public void global(LevelTickReadiness live, long now) {}

        @Override public void world(LevelTickReadiness live, long now) {
            boolean runs = rate.runs();
            if (runs) time++;
            trace.add("blocks " + time + " " + labels(live.takeBlocks(time, 10, runs)) + " " + epochs(live));
            if (attempt == 4) {
                live.entitiesLoaded(ENTITIES, true);
                live.simulationDistanceUpdated();
                trace.add("between queues " + epochs(live));
            }
            trace.add("fluids " + time + " " + labels(live.takeFluids(time, 10, runs)) + " " + epochs(live));
        }

        @Override public RegionScheduler.Placement barrier(LevelTickReadiness live) {
            int x = attempt == 2 ? -1 : 0;
            return new RegionScheduler.Placement(List.of(),
                    List.of(new RegionLayout.Ticket(1, x, -1, 0), new RegionLayout.Ticket(1, 20, -1, 0)));
        }

        @Override public void finish(LevelTickReadiness live, long now) {
            trace.add("barrier " + attempt + " " + whole.view().layout().owner(1, 0, -1) + " " + epochs(live));
            if (attempt == 2) {
                live.simulationDistanceUpdated();
                trace.add("distance edge " + epochs(live));
            }
            if (attempt == 3) {
                live.simulationLevel(RANGE, 32);
                live.applyDistanceWakes();
                trace.add("range edge " + epochs(live));
                live.bodyPromoted(BODY);
                trace.add("body edge " + epochs(live));
            }
            if (attempt == 5) loop.requestStop();
        }

        String run() throws InterruptedException {
            long[] nanos = {0};
            loop = new TickLoop(rate, whole, warning -> { throw new AssertionError(warning); },
                    () -> nanos[0], duration -> nanos[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("complete " + running.completedTicks() + " " + time + " " + epochs(readiness));
            }
            return String.join("\n", trace) + "\n";
        }
    }

    private static void targetedEdges() {
        for (boolean missingRange : new boolean[]{true, false}) {
            var ready = new LevelTickReadiness(queue(1), queue(2), true);
            ready.bodyPromoted(RANGE);
            if (missingRange) ready.entitiesLoaded(RANGE, true);
            else ready.simulationLevel(RANGE, 32);
            ready.applyDistanceWakes();
            eq(labels(ready.takeBlocks(41, 10, true)), "-");
            eq(labels(ready.takeFluids(41, 10, true)), "-");
            if (missingRange) ready.simulationLevel(RANGE, 32);
            else ready.entitiesLoaded(RANGE, true);
            ready.applyDistanceWakes();
            eq(ready.epochs(), new LevelTickReadiness.Epochs(2, 2, 2));
            eq(labels(ready.takeBlocks(42, 10, true)), "0:41");
            eq(labels(ready.takeFluids(42, 10, true)), "0:41");
        }
    }

    private static void optionalEntities() {
        var ready = new LevelTickReadiness(queue(1), queue(2), false);
        ready.bodyPromoted(RANGE);
        ready.bodyPromoted(RANGE);
        ready.simulationLevel(RANGE, 32);
        eq(ready.epochs(), new LevelTickReadiness.Epochs(2, 0, 0));
        eq(labels(ready.takeBlocks(41, 10, true)), "0:41");
        ready.bodyDemoted(RANGE);
        eq(labels(ready.takeFluids(41, 10, true)), "-");
        eq(ready.epochs(), new LevelTickReadiness.Epochs(2, 2, 2));
        ready.bodyPromoted(RANGE);
        eq(labels(ready.takeFluids(42, 10, true)), "0:41");
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run();
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(LevelTickReadinessTest.class.getResourceAsStream(
                "level-tick-readiness-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        targetedEdges();
        optionalEntities();
    }
}
