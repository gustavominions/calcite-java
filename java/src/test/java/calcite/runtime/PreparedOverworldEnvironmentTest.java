package calcite.runtime;

import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldEnvironment;
import calcite.world.PreparedOverworldEnvironment.Change;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.world.PreparedOverworldTick;
import calcite.world.SavedWorldClocks;
import calcite.world.WorldgenRandom;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class PreparedOverworldEnvironmentTest {
    private static final String SKY = "minecraft:gameplay/sky_light_level";
    private static final List<Map<?, ?>> TIMELINES = List.of(Map.of("clock", "minecraft:overworld", "tracks",
            Map.of(SKY, Map.of("modifier", "override", "ease", "linear", "keyframes",
                    List.of(Map.of("ticks", 1000, "value", 15f), Map.of("ticks", 1100, "value", 4f))))));

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static int bits(float f) { return Float.floatToRawIntBits(f); }

    private static int eventId(Change change) {
        return switch (change) {
            case START_RAINING -> 1;
            case STOP_RAINING -> 2;
            case RAIN_LEVEL -> 7;
            case THUNDER_LEVEL -> 8;
        };
    }

    private static boolean sampled(int tick, int last) {
        return tick <= 4 || tick == 19 || tick == 20 || tick == 21 || tick == 22
                || (tick >= 79 && tick <= 83) || tick == last;
    }

    private static final class Owner implements WholeRegions.Work<PreparedOverworldTick> {
        private final String label;
        private final int count;
        private final PreparedOverworldTick level;
        private final PreparedOverworldEnvironment atmosphere;
        private final WorldgenRandom.Legacy random = new WorldgenRandom.Legacy(26041);
        private final TickRate rate = new TickRate();
        private final List<String> trace;
        private TickLoop loop;
        private Thread thread;
        private int attempt;

        Owner(String label, Weather start, boolean weathered, int count, List<String> trace) {
            this.label = label;
            this.count = count;
            this.trace = trace;
            rate.setFrozen(true);
            var data = LevelData.parse(new CompoundTag(Map.of("Time", new LongTag(40))));
            var clocks = SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of("overworld",
                    new CompoundTag(Map.of("total_ticks", new LongTag(1000),
                            "partial_tick", new FloatTag(0.75f), "rate", new FloatTag(0.5f)))))));
            level = new PreparedOverworldTick(data, clocks, new ScheduledBlockTicks(), new ScheduledBlockTicks());
            atmosphere = new PreparedOverworldEnvironment(start, weathered, Map.of(), TIMELINES);
        }

        @Override public boolean packets(PreparedOverworldTick world, long now) {
            if (++attempt == 1) thread = Thread.currentThread();
            if (attempt > count) throw new AssertionError("owner did not stop");
            eq(now, attempt * rate.nanos());
            if (attempt == 2) rate.setFrozen(false);
            return true;
        }

        @Override public void global(PreparedOverworldTick world, long now) {
            world.advanceClocks(rate.runs(), attempt != 2 && attempt != 3);
        }

        @Override public void world(PreparedOverworldTick world, long now) {
            eq(Thread.currentThread(), thread);
            var climate = world.updateEnvironment(atmosphere, rate.runs(), attempt != 3, random::nextInt);
            var events = climate.changes();
            var sky = climate.sky();
            long before = world.gameTime();
            world.tickTime(rate.runs(), time -> eq(time, before + 1));
            if (!sampled(attempt, count) && events.stream().noneMatch(e ->
                    e.change() == Change.START_RAINING || e.change() == Change.STOP_RAINING)) return;
            var clock = world.clocks().clocks().getFirst();
            var weather = atmosphere.weather();
            var levels = atmosphere.levels();
            trace.add(label + " " + attempt + " " + before + " " + world.gameTime() + " " + clock.totalTicks() + " "
                    + bits(clock.partialTick()) + " " + world.clocks().dirty() + " " + weather.clearTime() + " "
                    + weather.rainTime() + " " + weather.thunderTime() + " " + weather.raining() + " "
                    + weather.thundering() + " " + weather.dirty() + " " + bits(levels.rainLevel()) + " "
                    + bits(levels.thunderLevel()) + " " + bits(sky.light()) + " " + sky.darken() + " " + random.rawSeed());
            for (var e : events) trace.add("event " + eventId(e.change()) + " " + bits(e.value()) + " " + e.everyone());
        }

        @Override public RegionScheduler.Placement barrier(PreparedOverworldTick world) { return RegionScheduler.Placement.empty(); }
        @Override public void finish(PreparedOverworldTick world, long now) { if (attempt == count) loop.requestStop(); }

        void run() throws InterruptedException {
            long[] nano = {0};
            loop = new TickLoop(rate, new WholeRegions<>(level, this), warning -> { throw new AssertionError(warning); },
                    () -> nano[0], duration -> nano[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                eq(running.completedTicks(), (long) count);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var trace = new ArrayList<String>();
        new Owner("fade", new Weather(1, 8, 9, true, true, false), true, 86, trace).run();
        new Owner("start", new Weather(0, 1, 1, false, false, false), true, 24, trace).run();
        new Owner("dry", new Weather(0, 8, 9, true, true, false), false, 4, trace).run();
        String got = String.join("\n", trace) + "\n";
        try (var fixture = Objects.requireNonNull(PreparedOverworldEnvironmentTest.class
                .getResourceAsStream("prepared-overworld-weather-26.4.1.txt"))) {
            eq(got, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(got);
    }
}
