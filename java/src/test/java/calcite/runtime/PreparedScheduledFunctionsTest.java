package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldTick;
import calcite.world.SavedScheduledFunctions;
import calcite.world.SavedScheduledFunctions.Callback;
import calcite.world.SavedScheduledFunctions.Kind;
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

public final class PreparedScheduledFunctionsTest {
    private static final ChunkPos CENTER = new ChunkPos(0, 0);

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static Tag event(long time, String name, String type, String id) {
        return new CompoundTag(Map.of("trigger_time", new LongTag(time), "id", new StringTag(name),
                "callback", new CompoundTag(Map.of("type", new StringTag(type), "id", new StringTag(id)))));
    }

    private static CompoundTag events(List<Tag> fields) {
        return new CompoundTag(Map.of("events", new ListTag(fields.isEmpty() ? 0 : 10, fields)));
    }

    private static Callback function(String name) { return new Callback(Kind.FUNCTION, "test:" + name); }

    private static final class Owner implements WholeRegions.Work<PreparedOverworldTick> {
        final TickRate rate = new TickRate();
        final List<String> trace = new ArrayList<>();
        final SavedScheduledFunctions scheduled;
        final PreparedOverworldTick level;
        TickLoop loop;
        Thread thread;
        int attempt;

        Owner() {
            scheduled = SavedScheduledFunctions.load(Optional.of(events(List.of(
                    event(44, "last", "function", "test:last"),
                    event(42, "pair", "minecraft:function", "test:first"),
                    event(40, "late", ":function", "old"),
                    event(42, "#group", "function_tag", ":group"),
                    event(42, "pair", "function", "test:duplicate"),
                    event(43, "next", "function", "test:next")))));
            var fresh = SavedScheduledFunctions.load(Optional.empty());
            var empty = SavedScheduledFunctions.load(Optional.of(events(List.of())));
            trace.add("initial " + fresh.dirty() + " " + empty.dirty() + " " + scheduled.dirty());
            var initial = scheduled.pack();
            eq(SavedScheduledFunctions.load(Optional.of(initial)).packed(), initial);
            emit("initial_data", initial);
            scheduled.schedule("pair", 42, function("another_duplicate"));
            trace.add("duplicate " + scheduled.dirty());

            var blocks = new ScheduledBlockTicks();
            var fluids = new ScheduledBlockTicks();
            var metadata = LevelData.parse(new CompoundTag(Map.of("Time", new LongTag(41))));
            blocks.register(CENTER, List.of(new Saved(3, new BlockPos(3, 64, 0), 1, 0)));
            fluids.register(CENTER, List.of(new Saved(5, new BlockPos(5, 64, 0), 1, 0)));
            level = new PreparedOverworldTick(metadata, SavedWorldClocks.load(Optional.empty()), blocks, fluids);
            level.makeSendable(List.of(CENTER));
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
            if (attempt >= 4) rate.setFrozen(false);
            return true;
        }

        @Override public void global(PreparedOverworldTick world, long now) {
            world.advanceClocks(rate.runs(), false);
        }

        @Override public void world(PreparedOverworldTick world, long now) {
            world.tickTime(rate.runs(), scheduled, (time, ref) -> {
                eq(time, world.gameTime());
                var kind = ref.kind() == Kind.FUNCTION ? "function" : "tag";
                row("due " + time + " " + kind + " " + ref.id());
                if (ref.equals(function("first"))) scheduled.schedule("appended", time + 1, function("appended"));
            });
            if (!rate.runs()) row("frozen " + attempt + " " + world.gameTime());
            world.runScheduled(rate.runs(), () -> Set.of(CENTER),
                    w -> row("block " + world.gameTime() + " " + w.tick().kind() + " " + w.tick().trigger()),
                    w -> row("fluid " + world.gameTime() + " " + w.tick().kind() + " " + w.tick().trigger()));
        }

        @Override public RegionScheduler.Placement barrier(PreparedOverworldTick world) {
            var ids = scheduled.ids().stream().sorted().toList();
            row("barrier " + attempt + " " + world.gameTime() + " " + scheduled.dirty() + " [" + String.join(",", ids) + "]");
            if (attempt == 2) {
                row("clear overdue " + scheduled.remove("late"));
                emit("after_step", scheduled.packed());
                eq(scheduled.dirty(), true);
            }
            eq(world.clocks().clocks().getFirst().totalTicks(), 0L);
            return RegionScheduler.Placement.empty();
        }

        @Override public void finish(PreparedOverworldTick world, long now) { if (attempt == 5) loop.requestStop(); }

        private void row(String line) {
            eq(Thread.currentThread(), thread);
            trace.add(line);
        }

        private void emit(String label, CompoundTag payload) {
            try {
                trace.add(label + " " + HexFormat.of().formatHex(NbtCodec.writeNamed(new Named("", payload))));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        String run() throws InterruptedException {
            long[] nano = {0};
            loop = new TickLoop(rate, new WholeRegions<>(level, this), warning -> { throw new AssertionError(warning); },
                    () -> nano[0], duration -> nano[0] += duration);
            try (var running = loop) {
                running.start();
                running.awaitStopped();
                if (running.failure().isPresent()) throw new AssertionError(running.failure().orElseThrow());
                emit("final_data", scheduled.pack());
                trace.add("complete " + running.completedTicks() + " " + scheduled.dirty());
            }
            return String.join("\n", trace) + "\n";
        }
    }

    public static void main(String[] args) throws Exception {
        String trace = new Owner().run();
        try (var fixture = Objects.requireNonNull(PreparedScheduledFunctionsTest.class
                .getResourceAsStream("prepared-scheduled-functions-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
    }
}
