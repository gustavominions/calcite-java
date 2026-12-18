package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Named;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldTick;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedWorldClocks;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class PreparedTickSnapshotTest {
    private static final ChunkPos CENTER = new ChunkPos(0, 0), NEIGHBOR = new ChunkPos(1, 0);
    private static final SavedChunkTicks.Names BLOCKS = names("air", "stone_button", "oak_button", "redstone_wire");
    private static final SavedChunkTicks.Names FLUIDS = names("empty", "water", "lava");
    private static final SavedChunkTicks CODEC = new SavedChunkTicks(BLOCKS, FLUIDS);

    private static SavedChunkTicks.Names names(String... values) {
        var keys = List.of(values).stream().map(v -> "minecraft:" + v).toList();
        return new SavedChunkTicks.Names() {
            public String name(int kind) { return keys.get(kind); }
            public int id(String key) { return keys.indexOf(key); }
        };
    }

    private static CompoundTag data(long time) { return new CompoundTag(Map.of("Time", new LongTag(time))); }

    private static Saved saved(int kind, int x, int delay, int priority) {
        return new Saved(kind, new BlockPos(x, 64, 0), delay, priority);
    }

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static final class Owner implements WholeRegions.Work<Owner> {
        final TickRate rate = new TickRate();
        final List<String> trace = new ArrayList<>();
        ScheduledBlockTicks blocks, fluids;
        PreparedOverworldTick level;
        TickLoop loop;
        Thread thread;
        int attempt;

        Owner() {
            var clocks = new CompoundTag(Map.of("overworld", new CompoundTag(Map.of(
                            "total_ticks", new LongTag(1000), "partial_tick", new FloatTag(0.75F),
                            "rate", new FloatTag(0.5F))),
                    "minecraft:the_end", new CompoundTag(Map.of(
                            "total_ticks", new LongTag(-5), "rate", new FloatTag(1.25F),
                            "paused", new ByteTag((byte) 1)))));
            prepare(data(40), clocks);
            blocks.register(CENTER, List.of(saved(1, 3, 1, 0), saved(2, 5, 3, 1), saved(3, 7, 2, 0)));
            blocks.register(NEIGHBOR, List.of(saved(1, 17, 2, -1)));
            fluids.register(CENTER, List.of(saved(1, 3, 1, 0), saved(2, 5, 3, 0), saved(1, 7, 3, 0)));
            fluids.register(NEIGHBOR);
            startChunk(CENTER);
        }

        private void prepare(CompoundTag metadata, CompoundTag clocks) {
            blocks = new ScheduledBlockTicks();
            fluids = new ScheduledBlockTicks();
            level = new PreparedOverworldTick(LevelData.parse(metadata),
                    SavedWorldClocks.load(Optional.of(clocks)), blocks, fluids);
        }

        private void startChunk(ChunkPos chunk) {
            blocks.unpack(chunk, level.gameTime());
            fluids.unpack(chunk, level.gameTime());
        }

        private void row(String line) {
            eq(Thread.currentThread(), thread);
            trace.add(line);
        }

        public boolean packets(Owner live, long now) {
            if (++attempt == 1) thread = Thread.currentThread();
            if (attempt > 4) throw new AssertionError("owner did not stop");
            eq(now, attempt * rate.nanos());
            return true;
        }

        public void global(Owner live, long now) { level.advanceClocks(rate.runs(), true); }

        public void world(Owner live, long now) {
            level.tickTime(rate.runs(), time -> {});
            var clock = level.clocks().clocks().getFirst();
            row("level " + level.gameTime() + " " + clock.totalTicks() + " "
                    + Float.floatToRawIntBits(clock.partialTick()) + " " + level.clocks().dirty());
            level.runScheduled(rate.runs(), () -> attempt < 3 ? Set.of(CENTER) : Set.of(CENTER, NEIGHBOR),
                    tick -> tick("block", BLOCKS, tick), tick -> tick("fluid", FLUIDS, tick));
        }

        private void tick(String kind, SavedChunkTicks.Names names, Owned work) {
            var tick = work.tick();
            row(kind + " " + names.name(tick.kind()) + " " + tick.position().x() + " " + tick.trigger() + " " + tick.order());
        }

        private CompoundTag throughNbt(String label, CompoundTag tag) {
            try {
                byte[] bytes = NbtCodec.writeNamed(new Named("", tag));
                row(label + " " + HexFormat.of().formatHex(bytes));
                return (CompoundTag) NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        public RegionScheduler.Placement barrier(Owner live) {
            if (attempt == 1) {
                var absent = new ChunkPos(-1, 0);
                var snapshot = level.snapshot(List.of(CENTER, NEIGHBOR, absent), CODEC);
                eq(snapshot.chunkFields().keySet(), Set.of(CENTER, NEIGHBOR));
                eq(blocks.count(), 3L);
                eq(fluids.count(), 2L);
                eq(level.clocks().dirty(), true);
                var metadata = throughNbt("time", snapshot.levelTime());
                var clocks = throughNbt("clocks", snapshot.clockData());
                var center = throughNbt("center", snapshot.chunkFields().get(CENTER));
                var neighbor = throughNbt("neighbor", snapshot.chunkFields().get(NEIGHBOR));
                prepare(metadata, clocks);
                row("reload " + level.gameTime() + " " + level.clocks().clocks().getFirst().totalTicks()
                        + " " + level.clocks().dirty());
                var saved = Map.of(CENTER, center, NEIGHBOR, neighbor);
                for (var where : List.of(CENTER, NEIGHBOR)) {
                    var queues = CODEC.read(where, saved.get(where));
                    blocks.register(where, queues.blocks());
                    fluids.register(where, queues.fluids());
                }
                startChunk(CENTER);
            }
            if (attempt == 2) startChunk(NEIGHBOR);
            if (attempt == 4) row("left " + blocks.count() + " " + fluids.count());
            return RegionScheduler.Placement.empty();
        }

        public void finish(Owner live, long now) { if (attempt == 4) loop.requestStop(); }

        String run() throws InterruptedException {
            long[] nano = {0};
            loop = new TickLoop(rate, new WholeRegions<>(this, this), warning -> { throw new AssertionError(warning); },
                    () -> nano[0], duration -> nano[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                eq(running.completedTicks(), 4L);
            }
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run();
        try (var fixture = Objects.requireNonNull(PreparedTickSnapshotTest.class.getResourceAsStream("prepared-tick-snapshot-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
    }
}
