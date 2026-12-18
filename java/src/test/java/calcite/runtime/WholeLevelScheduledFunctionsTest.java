package calcite.runtime;

import calcite.runtime.WholeLevelTicks.Level;
import calcite.runtime.WholeLevelTicks.Turn;
import calcite.world.SavedScheduledFunctions;
import calcite.world.SavedScheduledFunctions.Callback;
import calcite.world.SavedScheduledFunctions.Kind;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class WholeLevelScheduledFunctionsTest {
    private static final String OVERWORLD = "minecraft:overworld";

    private static Callback function(String path) { return new Callback(Kind.FUNCTION, "test:" + path); }

    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    private static final class Owner implements WholeRegions.Work<WholeLevelTicks>, WholeLevelTicks.Work {
        final WholeLevelTicks time = new WholeLevelTicks(41);
        final TickRate rate = new TickRate();
        final SavedScheduledFunctions scheduled = SavedScheduledFunctions.load(Optional.empty());
        final List<String> trace = new ArrayList<>();
        final long[] published = {41, 41, 41, 41, 41, 41};
        final List<Level> registered = new ArrayList<>(List.of(new Level(OVERWORLD, true),
                new Level("test:beta", true), new Level("minecraft:the_nether", true),
                new Level("test:late", false), new Level("minecraft:the_end", true), new Level("test:asleep", false)));
        int attempt;
        TickLoop loop;

        Owner() {
            rate.setFrozen(true);
            eq(rate.step(1), true);
            scheduled.schedule("test:overdue", 40, function("overdue"));
            scheduled.schedule("test:clear-me", 42, function("clear-me"));
            scheduled.schedule("#test:group", 42, new Callback(Kind.FUNCTION_TAG, "test:group"));
        }

        @Override public boolean packets(WholeLevelTicks live, long now) {
            if (++attempt > 4) throw new AssertionError("owner did not stop");
            boolean ready = attempt > 1;
            trace.add("gate " + attempt + " " + ready + " " + live.gameTime() + " " + rate.stepping());
            if (attempt == 4) rate.setFrozen(false);
            return ready;
        }

        @Override public void global(WholeLevelTicks live, long now) {
            trace.add("global " + attempt + " " + rate.runs() + " " + live.gameTime());
            if (!rate.runs()) return;
            String name = attempt == 2 ? "first-global" : "second-global";
            scheduled.schedule("test:" + name, live.gameTime() + 1, function(name));
            if (attempt == 4) registered.set(3, new Level("test:late", true));
        }

        @Override public void world(WholeLevelTicks live, long now) {
            live.tick(registered, rate.runs(), this, scheduled, this::due);
        }

        @Override public void beforeTime(Turn turn) { level("before", turn); }

        @Override public void timeAdvanced(long now) {
            Arrays.fill(published, now);
            trace.add("publish " + now + " " + published.length);
        }

        private void due(long now, Callback callback) {
            eq(now, time.gameTime());
            for (long observed : published) eq(observed, now);
            trace.add("due " + now + " " + (callback.kind() == Kind.FUNCTION ? "function " : "tag ") + callback.id());
            if (callback.id().equals("test:overdue")) trace.add("clear " + scheduled.remove("test:clear-me"));
            if (callback.id().equals("test:first-global")) scheduled.schedule("test:from-due", now + 1, function("from-due"));
        }

        @Override public void afterTime(Turn turn) { level("after", turn); }

        private void level(String phase, Turn turn) {
            eq(turn.gameTime(), time.gameTime());
            eq(turn.gameTime(), published[registered.indexOf(turn.level())]);
            trace.add(phase + " " + turn.level().id() + " " + turn.gameTime() + " " + turn.runsNormally());
        }

        @Override public RegionScheduler.Placement barrier(WholeLevelTicks live) {
            trace.add("barrier " + attempt + " " + live.gameTime() + " " + scheduled.ids().stream().sorted().toList());
            return RegionScheduler.Placement.empty();
        }

        @Override public void finish(WholeLevelTicks live, long now) { if (attempt == 4) loop.requestStop(); }

        String run() throws InterruptedException {
            long[] nano = {0};
            loop = new TickLoop(rate, new WholeRegions<>(time, this), warning -> { throw new AssertionError(warning); },
                    () -> nano[0], duration -> nano[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("complete " + running.completedTicks() + " " + time.gameTime());
            }
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run();
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(WholeLevelScheduledFunctionsTest.class.getResourceAsStream(
                "whole-level-scheduled-functions-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
