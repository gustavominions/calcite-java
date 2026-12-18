package calcite.runtime;

import calcite.runtime.WholeLevelTicks.Level;
import calcite.runtime.WholeLevelTicks.Turn;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.world.AdvanceTimeRule;
import calcite.world.SavedWorldClocks;
import calcite.world.WorldClockBanks;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class WholeLevelClockBanksTest {
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether",
            END = "minecraft:the_end", LATE = "test:late";

    private static SavedWorldClocks bank(long total, float partial, float rate) {
        var state = new CompoundTag(Map.of("total_ticks", new LongTag(total),
                "partial_tick", new FloatTag(partial), "rate", new FloatTag(rate)));
        return SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(OVERWORLD, state))));
    }

    private static String clock(WorldClockBanks banks, String dimension) {
        var clock = banks.effective(dimension).clocks().getFirst();
        return clock.totalTicks() + ":" + Float.floatToRawIntBits(clock.partialTick());
    }

    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    private static WorldClockBanks initialBanks() {
        return new WorldClockBanks(bank(1000, 0.75f, 0.5f),
                Map.of(END, bank(900, 0.5f, 2f), LATE, bank(70, 0.25f, 1.5f)));
    }

    private static final class Owner implements WholeRegions.Work<WholeLevelTicks>, WholeLevelTicks.Work {
        final WholeLevelTicks level = new WholeLevelTicks(40);
        final TickRate rate = new TickRate();
        final List<String> trace = new ArrayList<>();
        final WorldClockBanks initial = initialBanks();
        WorldClockBanks clocks = initial;
        TickLoop loop;
        long stamp;
        int attempt;

        Owner() {
            rate.setFrozen(true);
            eq(rate.step(1), true);
        }

        @Override public boolean packets(WholeLevelTicks live, long now) {
            if (++attempt > 5) throw new AssertionError("owner did not stop");
            stamp = now;
            if (attempt == 4) rate.setFrozen(false);
            trace.add("gate " + attempt + " " + now + " " + live.gameTime() + " " + rate.stepping());
            return attempt > 1;
        }

        @Override public void global(WholeLevelTicks live, long now) {
            eq(now, stamp);
            boolean advance = AdvanceTimeRule.readCanonical(Optional.of(new FloatTag(attempt == 4 ? -0.0f : 0.5f)))
                    .advanceTime();
            var previous = clocks;
            clocks = clocks.tick(rate.runs(), advance);
            if (!rate.runs() || !advance) eq(clocks, previous);
            trace.add("global " + stamp + " " + live.gameTime() + " " + rate.runs() + " " + advance + " "
                    + clock(clocks, OVERWORLD) + " " + clock(clocks, END) + " " + clock(clocks, LATE));
        }

        @Override public void world(WholeLevelTicks live, long now) {
            eq(now, stamp);
            live.tick(List.of(new Level(OVERWORLD, true), new Level(LATE, attempt == 5),
                    new Level(NETHER, true), new Level(END, true)), rate.runs(), this);
        }

        @Override public void beforeTime(Turn turn) { if (turn.level().id().equals(OVERWORLD)) observe("before", turn); }

        @Override public void timeAdvanced(long gameTime) { eq(gameTime, level.gameTime()); }

        @Override public void afterTime(Turn turn) { observe("after", turn); }

        private void observe(String phase, Turn turn) {
            eq(turn.gameTime(), level.gameTime());
            trace.add(phase + " " + stamp + " " + turn.level().id() + " " + turn.gameTime() + " "
                    + clock(clocks, turn.level().id()));
        }

        @Override public RegionScheduler.Placement barrier(WholeLevelTicks live) { return RegionScheduler.Placement.empty(); }

        @Override public void finish(WholeLevelTicks live, long now) {
            eq(now, stamp);
            if (attempt == 5) loop.requestStop();
        }

        String run() throws InterruptedException {
            long[] nanos = {0};
            loop = new TickLoop(rate, new WholeRegions<>(level, this), warning -> { throw new AssertionError(warning); },
                    () -> nanos[0], duration -> nanos[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("complete " + running.completedTicks() + " " + level.gameTime());
            }
            eq(initial.effective(OVERWORLD).clocks().getFirst().totalTicks(), 1000L);
            eq(initial.effective(LATE).clocks().getFirst().totalTicks(), 70L);
            return String.join("\n", trace) + "\n";
        }
    }

    private static final class Cadence implements WholeRegions.Work<WholeLevelTicks>, WholeLevelTicks.Work {
        final WholeLevelTicks levels = new WholeLevelTicks(40);
        final TickRate rate = new TickRate();
        final List<String> trace = new ArrayList<>();
        WorldClockBanks clocks = initialBanks();
        TickLoop loop;
        int attempt;

        @Override public boolean packets(WholeLevelTicks live, long now) {
            if (++attempt > 42) throw new AssertionError("owner did not stop");
            if (attempt == 20 || attempt == 41) {
                trace.add("hold " + attempt + " " + loop.completedTicks() + " " + live.gameTime());
                return false;
            }
            rate.setFrozen(attempt >= 21 && attempt < 41);
            return true;
        }

        @Override public void global(WholeLevelTicks live, long now) {
            long accepted = loop.completedTicks() + 1;
            clocks = clocks.tick(rate.runs(), true);
            if (accepted % 20 == 0) {
                trace.add("age " + attempt + " " + accepted + " " + now + " " + live.gameTime()
                        + " " + clock(clocks, OVERWORLD) + " " + clock(clocks, END) + " " + rate.runs());
            }
        }

        @Override public void world(WholeLevelTicks live, long now) {
            live.tick(List.of(new Level(OVERWORLD, true), new Level(END, true)), rate.runs(), this);
            long accepted = loop.completedTicks() + 1;
            if (accepted % 20 == 0) trace.add("after age " + accepted + " " + live.gameTime());
        }

        @Override public void beforeTime(Turn turn) {}
        @Override public void timeAdvanced(long gameTime) {}
        @Override public void afterTime(Turn turn) {}

        @Override public RegionScheduler.Placement barrier(WholeLevelTicks live) {
            return RegionScheduler.Placement.empty();
        }

        @Override public void finish(WholeLevelTicks live, long now) { if (attempt == 42) loop.requestStop(); }

        String run() throws InterruptedException {
            long[] nanos = {0};
            loop = new TickLoop(rate, new WholeRegions<>(levels, this), warning -> { throw new AssertionError(warning); },
                    () -> nanos[0], duration -> nanos[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("cadence complete " + running.completedTicks() + " " + levels.gameTime());
            }
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run() + new Cadence().run();
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(WholeLevelClockBanksTest.class.getResourceAsStream(
                "whole-level-clock-banks-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
