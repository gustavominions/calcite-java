package calcite.runtime;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.AdvanceTimeRule;
import calcite.world.PreparedOverworldTick;
import calcite.world.PreparedOverworldTick.Readiness;
import calcite.world.PreparedOverworldTick.Snapshot;
import calcite.world.SavedChunkTicks;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class PreparedOverworldResumeTest {
    private static final ChunkPos CENTER = new ChunkPos(0, 0), NEIGHBOR = new ChunkPos(1, 0);
    private static final List<ChunkPos> BOTH = List.of(CENTER, NEIGHBOR);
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

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static String fixture(String name) throws IOException {
        try (var in = Objects.requireNonNull(PreparedOverworldResumeTest.class.getResourceAsStream(name))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Snapshot saved() throws IOException {
        var tags = new HashMap<String, CompoundTag>();
        for (String line : fixture("prepared-tick-snapshot-26.4.1.txt").lines().toList()) {
            int space = line.indexOf(' ');
            String label = line.substring(0, space);
            if (Set.of("time", "clocks", "center", "neighbor").contains(label)) {
                byte[] payload = HexFormat.of().parseHex(line.substring(space + 1));
                tags.put(label, (CompoundTag) NbtCodec.readNamed(payload, NbtCodec.DEFAULT_LIMITS).tag());
            }
        }
        return new Snapshot(tags.get("time"), tags.get("clocks"),
                Map.of(CENTER, tags.get("center"), NEIGHBOR, tags.get("neighbor")));
    }

    private static final class Owner implements WholeRegions.Work<PreparedOverworldTick> {
        final TickRate rate = new TickRate();
        final List<String> trace = new ArrayList<>();
        final PreparedOverworldTick level;
        AdvanceTimeRule advanceTime;
        TickLoop loop;
        Thread thread;
        int attempt;

        Owner(Snapshot saved, AdvanceTimeRule advanceTime) {
            level = PreparedOverworldTick.restore(saved, CODEC);
            this.advanceTime = advanceTime;
            eq(level.snapshot(BOTH, CODEC), saved);
            rate.setFrozen(true);
            eq(rate.step(1), true);
        }

        @Override public boolean packets(PreparedOverworldTick world, long now) {
            if (++attempt == 1) thread = Thread.currentThread();
            if (attempt > 5) throw new AssertionError("owner did not stop");
            eq(now, attempt * rate.nanos());
            boolean ready = attempt > 1;
            row("gate " + attempt + " " + ready + " " + world.gameTime() + " " + rate.stepping());
            if (!ready) return false;
            if (attempt == 2) world.makeSendable(List.of(CENTER));
            if (attempt == 4) rate.setFrozen(false);
            if (attempt == 5) advanceTime = AdvanceTimeRule.readCanonical(Optional.of(new ByteTag((byte) 1)));
            return true;
        }

        @Override public void global(PreparedOverworldTick world, long now) {
            var previous = world.clocks();
            world.advanceClocks(rate.runs(), advanceTime.advanceTime());
            if (!advanceTime.advanceTime()) eq(world.clocks(), previous);
            var clock = world.clocks().clocks().getFirst();
            row("global " + attempt + " " + rate.runs() + " " + advanceTime.advanceTime() + " "
                    + clock.totalTicks() + " " + Float.floatToRawIntBits(clock.partialTick()) + " "
                    + Float.floatToRawIntBits(clock.rate()) + " " + world.clocks().dirty());
        }

        @Override public void world(PreparedOverworldTick world, long now) {
            world.tickTime(rate.runs(), time -> {});
            row("level " + attempt + " " + world.gameTime());
            world.runReadyScheduled(rate.runs(), () -> {
                eq(rate.runs(), true);
                var ticking = attempt >= 5 ? Set.of(CENTER, NEIGHBOR) : attempt == 4 ? Set.of(CENTER) : Set.<ChunkPos>of();
                return new Readiness(BOTH, ticking);
            }, work -> tick("block", BLOCKS, work), work -> tick("fluid", FLUIDS, work));
        }

        private void tick(String type, SavedChunkTicks.Names names, Owned work) {
            var tick = work.tick();
            row(type + " " + attempt + " " + work.chunk().pack() + " " + names.name(tick.kind()) + " "
                    + tick.position().x() + " " + tick.trigger() + " " + tick.order());
        }

        private void row(String line) {
            eq(Thread.currentThread(), thread);
            trace.add(line);
        }

        @Override public RegionScheduler.Placement barrier(PreparedOverworldTick world) {
            var snapshot = world.snapshot(BOTH, CODEC);
            var center = CODEC.read(CENTER, snapshot.chunkFields().get(CENTER));
            var neighbor = CODEC.read(NEIGHBOR, snapshot.chunkFields().get(NEIGHBOR));
            int blocks = center.blocks().size() + neighbor.blocks().size();
            int fluids = center.fluids().size() + neighbor.fluids().size();
            int c = center.blocks().isEmpty() ? 999 : center.blocks().getFirst().delay();
            int n = neighbor.blocks().isEmpty() ? 999 : neighbor.blocks().getFirst().delay();
            row("barrier " + attempt + " " + blocks + " " + fluids + " " + c + " " + n);
            return RegionScheduler.Placement.empty();
        }

        @Override public void finish(PreparedOverworldTick world, long now) { if (attempt == 5) loop.requestStop(); }

        String run() throws InterruptedException {
            var snapshot = level.snapshot(BOTH, CODEC);
            var center = CODEC.read(CENTER, snapshot.chunkFields().get(CENTER));
            var neighbor = CODEC.read(NEIGHBOR, snapshot.chunkFields().get(NEIGHBOR));
            int blocks = center.blocks().size() + neighbor.blocks().size();
            int fluids = center.fluids().size() + neighbor.fluids().size();
            trace.add("restored " + level.gameTime() + " " + level.clocks().clocks().getFirst().totalTicks() + " "
                    + level.clocks().dirty() + " " + blocks + " " + fluids);
            long[] nano = {0};
            loop = new TickLoop(rate, new WholeRegions<>(level, this), warning -> { throw new AssertionError(warning); },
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
        String trace = new Owner(saved(), AdvanceTimeRule.readCanonical(Optional.of(new ByteTag((byte) 0)))).run();
        eq(trace, fixture("prepared-overworld-resume-26.4.1.txt"));
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
    }
}
