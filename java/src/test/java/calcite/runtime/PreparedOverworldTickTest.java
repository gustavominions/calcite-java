package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldTick;
import calcite.world.SavedWorldClocks;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class PreparedOverworldTickTest {
    private static final ChunkPos CENTER = new ChunkPos(0, 0), NEIGHBOR = new ChunkPos(1, 0);

    private static Saved saved(int kind, int x, int delay, int priority) {
        return new Saved(kind, new BlockPos(x, 64, 0), delay, priority);
    }

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static final class Owner implements WholeRegions.Work<PreparedOverworldTick> {
        private final TickRate rate = new TickRate();
        private final ScheduledBlockTicks blocks = new ScheduledBlockTicks(), fluids = new ScheduledBlockTicks();
        private final ArrayList<String> trace = new ArrayList<>();
        private final PreparedOverworldTick overworld;
        private long attempt;
        private Thread thread;
        private TickLoop loop;

        Owner() {
            var metadata = LevelData.parse(new CompoundTag(Map.of("Time", new LongTag(40))));
            var clocks = SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of(
                    "overworld", new CompoundTag(Map.of(
                            "total_ticks", new LongTag(1000), "partial_tick", new FloatTag(0.75F),
                            "rate", new FloatTag(0.5F))),
                    "minecraft:the_end", new CompoundTag(Map.of(
                            "total_ticks", new LongTag(-5), "paused", new ByteTag((byte) 1)))))));
            overworld = new PreparedOverworldTick(metadata, clocks, blocks, fluids);
            blocks.register(CENTER, List.of(saved(30, 3, 1, 0), saved(31, 5, 2, 1)));
            blocks.register(NEIGHBOR, List.of(saved(32, 17, 1, -1)));
            fluids.register(CENTER, List.of(saved(70, 3, 1, 0)));
            fluids.register(NEIGHBOR, List.of(saved(71, 17, 1, 0)));
            for (var chunk : List.of(CENTER, NEIGHBOR)) {
                blocks.unpack(chunk, metadata.time());
                fluids.unpack(chunk, metadata.time());
            }
            rate.setFrozen(true);
            eq(rate.step(1), true);
        }

        private void line(String line) {
            eq(Thread.currentThread(), thread);
            trace.add(line);
        }

        @Override public boolean packets(PreparedOverworldTick world, long now) {
            if (++attempt == 1) thread = Thread.currentThread();
            if (attempt > 6) throw new AssertionError("owner did not stop");
            eq(attempt * rate.nanos(), now);
            boolean ready = attempt > 1, paused = attempt == 2;
            line("gate " + attempt + " " + ready + " " + paused + " " + rate.stepping());
            if (!ready || paused) return false;
            if (attempt == 5) rate.setFrozen(false);
            return true;
        }

        @Override public void global(PreparedOverworldTick world, long now) {
            boolean advance = attempt >= 5;
            world.advanceClocks(rate.runs(), advance);
            var clock = world.clocks().clocks().getFirst();
            line("global " + attempt + " " + rate.runs() + " " + advance + " " + world.gameTime()
                    + " " + clock.totalTicks() + " " + Float.floatToRawIntBits(clock.partialTick())
                    + " " + world.clocks().dirty());
        }

        @Override public void world(PreparedOverworldTick world, long now) {
            line("level " + attempt + " " + world.gameTime() + " " + world.clocks().clocks().getFirst().totalTicks());
            world.tickTime(rate.runs(), time -> line("due " + attempt + " " + time));
            world.runScheduled(rate.runs(), () -> {
                        eq(rate.runs(), true);
                        return attempt >= 5 ? Set.of(CENTER, NEIGHBOR) : Set.of(CENTER);
                    },
                    owned -> {
                        row("block", owned);
                        if (owned.tick().kind() == 30) {
                            eq(fluids.schedule(new Tick(72, new BlockPos(4, 64, 0), world.gameTime(), -1, 0)), true);
                        }
                    }, owned -> row("fluid", owned));
        }

        private void row(String kind, Owned owned) {
            var tick = owned.tick();
            line(kind + " " + attempt + " " + owned.chunk().pack() + " " + tick.kind() + " " + tick.trigger() + " " + tick.order());
        }

        @Override public RegionScheduler.Placement barrier(PreparedOverworldTick world) {
            line("barrier " + attempt + " " + world.gameTime() + " " + blocks.count() + " " + fluids.count());
            return RegionScheduler.Placement.empty();
        }

        @Override public void finish(PreparedOverworldTick world, long now) {
            if (attempt == 6) loop.requestStop();
        }

        String run() throws InterruptedException {
            long[] nano = {0};
            loop = new TickLoop(rate, new WholeRegions<>(overworld, this),
                    warning -> { throw new AssertionError(warning); },
                    () -> nano[0], duration -> nano[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                trace.add("complete " + running.completedTicks());
            }
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        var result = new Owner().run();
        try (var expected = Objects.requireNonNull(PreparedOverworldTickTest.class
                .getResourceAsStream("prepared-overworld-tick-26.4.1.txt"))) {
            eq(result, new String(expected.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(result);
    }
}
