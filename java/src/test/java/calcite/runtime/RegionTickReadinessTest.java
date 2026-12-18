package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class RegionTickReadinessTest {
    private static final ChunkPos LEFT = new ChunkPos(-1, -1), CENTER = new ChunkPos(0, -1);
    private static final Set<ChunkPos> BOTH = Set.of(LEFT, CENTER);

    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    private static RegionLayout.Snapshot layout(RegionLayout layout, int x) {
        layout.update(List.of(), List.of(new RegionLayout.Ticket(1, x, -1, 0), new RegionLayout.Ticket(1, 20, -1, 0)));
        return layout.snapshot();
    }

    private static long owner(RegionLayout.Snapshot layout, ChunkPos chunk) {
        return layout.owner(1, chunk.x(), chunk.z());
    }

    private static List<Saved> saved(int kind, int x, int delay, int priority) {
        return List.of(new Saved(kind, new BlockPos(x, 64, -1), delay, priority));
    }

    private static String drain(String label, ScheduledBlockTicks queue, RegionLayout.Snapshot layout,
                                long time, int max, Set<ChunkPos> ticking, boolean recheck) {
        var fields = queue.collect(time, max, ticking, recheck).stream().map(value -> {
            var tick = value.tick();
            return owner(layout, value.chunk()) + ":" + tick.position().x() + ":" + tick.trigger() + ":" + tick.order();
        }).toList();
        return label + " " + (fields.isEmpty() ? "-" : String.join(",", fields));
    }

    private static String trace() {
        var layout = new RegionLayout();
        var split = layout(layout, -1);
        var blocks = new ScheduledBlockTicks();
        var fluids = new ScheduledBlockTicks();
        blocks.register(CENTER, saved(1, 0, 2, -1));
        fluids.register(CENTER, saved(2, 0, 2, 0));
        blocks.register(LEFT, saved(1, -1, 2, 0));
        fluids.register(LEFT, saved(2, -1, 4, 0));
        blocks.unpack(CENTER, 40);
        fluids.unpack(CENTER, 40);

        var rows = new ArrayList<String>();
        rows.add("split " + owner(split, LEFT) + " " + owner(split, CENTER));
        rows.add(drain("stall blocks", blocks, split, 42, 10, Set.of(LEFT), false));
        rows.add(drain("stall fluids", fluids, split, 42, 10, Set.of(LEFT), false));
        rows.add("pending " + blocks.save(LEFT, 42).orElseThrow().getFirst().delay()
                + " " + fluids.save(LEFT, 42).orElseThrow().getFirst().delay());

        var shifted = layout(layout, 0);
        if (owner(split, CENTER) == owner(shifted, CENTER)) throw new AssertionError("no owner change");
        rows.add("shift " + owner(shifted, LEFT) + " " + owner(shifted, CENTER));
        blocks.unpack(LEFT, 42);
        fluids.unpack(LEFT, 42);
        eq(blocks.schedule(new Tick(1, new BlockPos(0, 64, -1), 42, -3, 0)), true);
        eq(fluids.schedule(new Tick(2, new BlockPos(0, 64, -1), 42, -3, 0)), true);
        rows.add(drain("held blocks", blocks, shifted, 43, 10, BOTH, false));
        rows.add(drain("held fluids", fluids, shifted, 43, 10, BOTH, false));

        fluids.wakeStalled(CENTER);
        rows.add(drain("wake fluids", fluids, shifted, 43, 10, BOTH, false));
        rows.add(drain("still held", blocks, shifted, 43, 10, BOTH, false));
        rows.add(drain("capped blocks", blocks, shifted, 44, 1, BOTH, true));
        rows.add(drain("rest blocks", blocks, shifted, 45, 10, BOTH, false));
        rows.add(drain("later fluids", fluids, shifted, 46, 10, BOTH, false));
        rows.add("empty " + blocks.count() + " " + fluids.count());
        return String.join("\n", rows) + "\n";
    }

    public static void main(String[] args) throws Exception {
        String trace = trace();
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(RegionTickReadinessTest.class.getResourceAsStream(
                "region-tick-readiness-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
