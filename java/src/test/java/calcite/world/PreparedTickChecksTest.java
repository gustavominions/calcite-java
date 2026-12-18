package calcite.world;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.LevelTickReadiness;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class PreparedTickChecksTest implements PreparedTickChecks.Work {
    private static final ChunkPos FIRST = new ChunkPos(1, 0), NEIGHBOR = new ChunkPos(0, 0),
            EMPTY = new ChunkPos(2, 0), NOT_FULL = new ChunkPos(3, 0);
    private final ScheduledBlockTicks blocks = new ScheduledBlockTicks(), fluids = new ScheduledBlockTicks();
    private final PreparedTickChecks checks = new PreparedTickChecks(blocks, fluids);
    private final LevelTickReadiness ready = new LevelTickReadiness(blocks, fluids, true);
    private final Set<ChunkPos> sendable = new HashSet<>();
    private final List<String> trace = new ArrayList<>();
    private final Map<ChunkPos, SavedChunkTicks.Queues> full = Map.of(
            FIRST, new SavedChunkTicks.Queues(List.of(saved(1, FIRST, 0)), List.of(saved(2, FIRST, 1))),
            NEIGHBOR, new SavedChunkTicks.Queues(List.of(saved(1, NEIGHBOR, 2)), List.of(saved(2, NEIGHBOR, 2))),
            EMPTY, new SavedChunkTicks.Queues(List.of(), List.of()));
    private boolean firstPrep = true;

    private static Saved saved(int kind, ChunkPos chunk, int delay) {
        return new Saved(kind, new BlockPos(chunk.x() * 16, 64, 0), delay, 0);
    }

    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    @Override public Optional<SavedChunkTicks.Queues> fullTicks(ChunkPos chunk) {
        trace.add("full " + chunk.x() + " " + full.containsKey(chunk));
        return Optional.ofNullable(full.get(chunk));
    }

    @Override public boolean sendable(ChunkPos chunk) { return sendable.contains(chunk); }

    @Override public void registered(ChunkPos chunk) {
        eq(blocks.loaded(chunk) && fluids.loaded(chunk), true);
        trace.add("register " + chunk.x());
    }

    @Override public void beforeUnpack(ChunkPos chunk) {
        trace.add("prep " + chunk.x());
        if (!chunk.equals(FIRST) || !firstPrep) return;
        firstPrep = false;
        eq(blocks.scheduled(FIRST), List.of());
        eq(fluids.scheduled(FIRST), List.of());
        boolean cross = fluids.schedule(new Tick(7, new BlockPos(0, 65, 0), 41, -1, 42));
        trace.add("neighbor " + cross);
        checks.note(EMPTY);
    }

    private void promote(ChunkPos chunk) {
        sendable.add(chunk);
        ready.bodyPromoted(chunk);
    }

    private void row(String label, long time, List<Owned> work) {
        var items = work.stream().map(t -> t.chunk().x() + ":" + t.tick().kind() + ":" + t.tick().trigger()).toList();
        trace.add(label + " " + time + " " + (items.isEmpty() ? "-" : String.join(",", items)));
    }

    private String run() {
        for (var chunk : List.of(FIRST, NEIGHBOR)) {
            ready.simulationLevel(chunk, 32);
            ready.entitiesLoaded(chunk, true);
        }
        promote(FIRST);
        for (var chunk : List.of(FIRST, NEIGHBOR, FIRST, NOT_FULL)) checks.note(chunk);

        checks.check(41, this);
        row("blocks", 41, ready.takeBlocks(41, 10, true));
        checks.check(41, this);
        row("fluids", 41, ready.takeFluids(41, 10, true));
        trace.add("pending " + blocks.save(NEIGHBOR, 41).orElseThrow().getFirst().delay() + " "
                + fluids.save(NEIGHBOR, 41).orElseThrow().getFirst().delay());
        eq(blocks.loaded(NOT_FULL) || fluids.loaded(NOT_FULL), false);

        promote(NEIGHBOR);
        checks.note(NEIGHBOR);
        checks.note(FIRST);
        checks.check(42, this);
        row("blocks", 42, ready.takeBlocks(42, 10, true));
        checks.check(42, this);
        row("fluids", 42, ready.takeFluids(42, 10, true));
        row("blocks", 44, ready.takeBlocks(44, 10, true));
        row("fluids", 44, ready.takeFluids(44, 10, true));
        trace.add("left " + blocks.count() + " " + fluids.count());
        return String.join("\n", trace) + "\n";
    }

    public static void main(String[] args) throws Exception {
        String trace = new PreparedTickChecksTest().run();
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(PreparedTickChecksTest.class.getResourceAsStream(
                "prepared-tick-checks-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
