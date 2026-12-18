package calcite.runtime;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class TickRateSnapshotTest {
    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    private static final class Owner implements WholeRegions.Work<TickRate> {
        final List<String> trace = new ArrayList<>();
        final TickRate rate = new TickRate();
        TickLoop loop;
        int attempt;

        private void row(String label, TickRate live) {
            var state = live.snapshot();
            trace.add(label + " " + Float.floatToRawIntBits(state.rate()) + " " + state.frozen()
                    + " " + state.stepsRemaining() + " " + live.runs());
        }

        @Override public boolean packets(TickRate live, long now) {
            if (++attempt > 5) throw new AssertionError("owner did not stop");
            row("gate " + attempt, live);
            return attempt > 1;
        }

        @Override public void global(TickRate live, long now) { row("accepted " + attempt, live); }

        @Override public void world(TickRate live, long now) {}

        @Override public RegionScheduler.Placement barrier(TickRate live) { return RegionScheduler.Placement.empty(); }

        @Override public void finish(TickRate live, long now) { if (attempt == 5) loop.requestStop(); }

        String run() throws InterruptedException {
            row("default", rate);
            rate.setRate(0.5f);
            row("clamp", rate);
            rate.setRate(47.125f);
            rate.setFrozen(true);
            eq(rate.step(3), true);
            var before = rate.snapshot();
            long[] nanos = {0};
            loop = new TickLoop(rate, new WholeRegions<>(rate, this), warning -> { throw new AssertionError(warning); },
                    () -> nanos[0], duration -> nanos[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("complete " + running.completedTicks());
            }
            eq(before, new TickRate.Snapshot(47.125f, true, 3));
            eq(rate.step(2), true);
            rate.setFrozen(false);
            row("thawed", rate);
            rate.tick();
            row("thawed tick", rate);
            rate.setFrozen(true);
            eq(rate.sprint(3), false);
            row("sprint", rate);
            rate.finishSprint();
            row("sprint done", rate);
            eq(rate.stopStepping(), true);
            row("steps stopped", rate);
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run();
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(TickRateSnapshotTest.class.getResourceAsStream(
                "tick-rate-snapshot-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
