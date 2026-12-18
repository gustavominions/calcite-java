package calcite.runtime;

import calcite.runtime.WholeLevelTicks.Level;
import calcite.runtime.WholeLevelTicks.Turn;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class WholeLevelTicksTest {
    private static List<Level> levels(int tick) {
        return List.of(new Level("minecraft:overworld", true),
                new Level("test:beta", true),
                new Level("minecraft:the_nether", tick != 5),
                new Level("test:late", tick >= 4),
                new Level("minecraft:the_end", tick != 4),
                new Level("test:alpha", true));
    }

    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    private static final class Owner implements WholeRegions.Work<WholeLevelTicks> {
        final TickRate rate = new TickRate();
        final WholeLevelTicks levels = new WholeLevelTicks(41);
        final List<String> trace = new ArrayList<>();
        TickLoop loop;
        Thread thread;
        int attempt;

        Owner() {
            rate.setFrozen(true);
            eq(rate.step(1), true);
        }

        private void line(String text) {
            eq(Thread.currentThread(), thread);
            trace.add(text);
        }

        @Override public boolean packets(WholeLevelTicks live, long now) {
            if (++attempt == 1) thread = Thread.currentThread();
            if (attempt > 5) throw new AssertionError("owner did not stop");
            eq(now, rate.nanos() * attempt);
            boolean ready = attempt > 1;
            line("gate " + attempt + " " + ready + " " + live.gameTime() + " " + rate.stepping());
            if (!ready) return false;
            if (attempt == 4) rate.setFrozen(false);
            return true;
        }

        @Override public void global(WholeLevelTicks live, long now) {
            line("global " + attempt + " " + rate.runs() + " " + live.gameTime());
        }

        @Override public void world(WholeLevelTicks live, long now) {
            live.tick(levels(attempt), rate.runs(), new WholeLevelTicks.Work() {
                private void observe(String phase, Turn turn) {
                    eq(turn.gameTime(), live.gameTime());
                    line(phase + " " + attempt + " " + turn.level().id() + " " + turn.gameTime() + " " + turn.runsNormally());
                }

                @Override public void beforeTime(Turn turn) { observe("before", turn); }

                @Override public void timeAdvanced(long gameTime) {
                    eq(gameTime, live.gameTime());
                    line("due " + attempt + " " + gameTime);
                }

                @Override public void afterTime(Turn turn) { observe("after", turn); }
            });
        }

        @Override public RegionScheduler.Placement barrier(WholeLevelTicks live) {
            line("barrier " + attempt + " " + live.gameTime());
            return RegionScheduler.Placement.empty();
        }

        @Override public void finish(WholeLevelTicks live, long now) { if (attempt == 5) loop.requestStop(); }

        String run() throws InterruptedException {
            long[] nano = {0};
            loop = new TickLoop(rate, new WholeRegions<>(levels, this), warning -> { throw new AssertionError(warning); },
                    () -> nano[0], duration -> nano[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("complete " + running.completedTicks() + " " + levels.gameTime());
            }
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run();
        try (var fixture = Objects.requireNonNull(WholeLevelTicksTest.class.getResourceAsStream("whole-level-tick-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
    }
}
