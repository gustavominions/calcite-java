package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.world.BlockPos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1BlockBreak.*;
import static calcite.plugin.CalciteV1BlockBreak.Phase.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.EARLY;
import static calcite.plugin.CalciteV1JoinQuit.Priority.NORMAL;
import static calcite.plugin.CalciteV1JoinQuit.Priority.OBSERVE;

public final class CalciteV1BlockBreakTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final String ONE = "0a00000001030005636f756e74000000010800026964000f6d696e6563726166743a73746f6e6500";
    private static final String EMPTY = "0000000000";
    private static final String FRAME = "0a09000564726f7073%s0b0003706f7300000003ffffffff00000040000000030300027870%s"
            + "030005737461746500000160040006706c61796572010000030000000800";
    private static final int FRAME_BYTES = FRAME.formatted(ONE, "00000005").length() / 2;
    private static final int EMPTY_BYTES = FRAME.formatted(EMPTY, "00000005").length() / 2;
    private static final Input INPUT = new Input(new BlockPos(-1, 64, 3), 352, 5, List.of(new Stack("minecraft:stone", 1)));
    private static final CalciteV1EventRegistration.Plan PLAN = new CalciteV1EventRegistration.Plan("fixture", Map.of(14L, 9), 2);
    private CalciteV1BlockBreakTest() {}

    public static void main(String[] args) throws IOException {
        rewardSettlement();
        var ran = new AtomicBoolean();
        try (var scheduler = new RegionScheduler<Void>(1)) {
            for (int i = 0; i < 2; i++) scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    exercise(turn);
                    ran.set(true);
                }
                @Override public void world(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {}
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(8, 0, -1, 0, 2, 0)), List.of());
                }
            });
        }
        if (!ran.get()) throw new AssertionError("region packet turn did not execute");
        System.out.println("CalciteV1BlockBreakTest: ok (native frames, late/fixed, signed XP, registryless drops, rollback, reward settlement, owner)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var dir = directory(turn.actor(), false);
        var one = field("drops", "09" + ONE);
        var clear = field("drops", "09" + EMPTY);
        var changed = field("drops", "09" + ONE.replace("6e7400000001", "6e7400000002"));
        List<Step> script = List.of(new ReadInput(), new ReadCancelled(),
                field("player", ""), field("pos", ""), field("state", ""), field("missing", ""),
                field("xp", ""), field("xp", "0300"), field("xp", "0100"), field("xp", "03ffffffd6"), new ReadInput(),
                field("drops", "0300000004"), changed, one, new ReadInput(), clear, new ReadInput(),
                new SetCancelled(2), new SetCancelled(1), new ReadCancelled());

        for (int status : new int[]{0, -1}) {
            var out = replay(turn, world, dir, PLAYER, INPUT, PROJECTED, false, PLAN, EARLY, invocation(false), script, status);
            if (out.target() != 0x1_0000_000eL || out.status() != status || out.cancelled() != (status >= 0))
                throw new AssertionError("wrong projected target or cancellation");
            if (status >= 0) {
                if (out.xp().orElseThrow() != -42 || out.drops() != Drops.CLEAR) throw new AssertionError("wrong detached proposal");
            } else if (out.xp().isPresent() || out.drops() != Drops.NONE) throw new AssertionError("negative return kept staged edits");
            if (settleRewards(INPUT, true, out.cancelled(), out.xp(), out.drops()).isPresent())
                throw new AssertionError("cancelled or failed callback proposed a reward change");
            wire(out, 0, ONE, "00000005");
            wire(out, 10, ONE, "ffffffd6");
            wire(out, 14, ONE, "ffffffd6");
            wire(out, 16, EMPTY, "ffffffd6");
            checks(out, FRAME_BYTES, 0, -10, -10, -10, -9, -1, -14, -1, 0, FRAME_BYTES, -1, -6, 0, FRAME_BYTES,
                    0, EMPTY_BYTES, -1, 0, 1);
        }
        var xpOnly = replay(turn, world, dir, PLAYER, INPUT, LATE_DROPS_FIXED, false, PLAN, EARLY, invocation(false), script, 0);
        if (xpOnly.cancelled() || xpOnly.xp().orElseThrow() != -42 || xpOnly.drops() != Drops.NONE)
            throw new AssertionError("fixed drops must remain even though XP can change");
        wire(xpOnly, 16, ONE, "ffffffd6");
        checks(xpOnly, FRAME_BYTES, 0, -10, -10, -10, -9, -1, -14, -1, 0, FRAME_BYTES, -10, -10, -10, FRAME_BYTES,
                -10, FRAME_BYTES, -1, -10, 0);

        var dropsOnly = replay(turn, world, dir, PLAYER, INPUT, LATE_XP_FIXED, false, PLAN, EARLY, invocation(false), script, 0);
        if (dropsOnly.cancelled() || dropsOnly.xp().isPresent() || dropsOnly.drops() != Drops.CLEAR)
            throw new AssertionError("fixed XP must remain even though drops can change");
        wire(dropsOnly, 16, EMPTY, "00000005");
        checks(dropsOnly, FRAME_BYTES, 0, -10, -10, -10, -9, -10, -10, -10, -10, FRAME_BYTES, -1, -6, 0, FRAME_BYTES,
                0, EMPTY_BYTES, -1, -10, 0);

        var observer = replay(turn, world, dir, PLAYER, INPUT, PROJECTED, false, PLAN, OBSERVE, invocation(false), script, 0);
        var bothFixed = replay(turn, world, dir, PLAYER, INPUT, LATE_BOTH_FIXED, false, PLAN, EARLY, invocation(false), script, 0);
        if (observer.target() != 0x4_0000_000eL) throw new AssertionError("observer target");
        for (var out : List.of(observer, bothFixed)) {
            if (out.cancelled() || out.xp().isPresent() || out.drops() != Drops.NONE) throw new AssertionError("forbidden proposal");
            wire(out, 16, ONE, "00000005");
            checks(out, FRAME_BYTES, 0, -10, -10, -10, -9, -10, -10, -10, -10, FRAME_BYTES, -10, -10, -10, FRAME_BYTES,
                    -10, FRAME_BYTES, -1, -10, 0);
        }

        var reordered = field("drops", "090a000000010800026964000f6d696e6563726166743a73746f6e65030005636f756e740000000100");
        var writtenBack = replay(turn, world, dir, PLAYER, INPUT, LATE, false, PLAN, EARLY, invocation(false),
                List.of(reordered, new ReadInput()), 0);
        if (writtenBack.drops() != Drops.PRESERVE) throw new AssertionError("equivalent unchanged spill should be preserved");
        wire(writtenBack, 1, ONE, "00000005");

        var afterClear = replay(turn, world, dir, PLAYER, INPUT, PROJECTED, true, PLAN, EARLY, invocation(false),
                List.of(clear, one, field("xp", "0300000001"), new ReadInput(), new SetCancelled(0)), 0);
        if (afterClear.cancelled() || afterClear.drops() != Drops.CLEAR || afterClear.xp().orElseThrow() != 1)
            throw new AssertionError("ordinary frame after clearing, or restored registryless item");
        var kept = settleRewards(INPUT, false, afterClear.cancelled(), afterClear.xp(), afterClear.drops()).orElseThrow();
        if (kept.xp().orElseThrow() != 1 || !kept.clearSpills())
            throw new AssertionError("existing spill and XP were not editable with drops off");
        wire(afterClear, 3, EMPTY, "00000001");
        checks(afterClear, 0, -6, 0, EMPTY_BYTES, 0);

        reject(() -> replay(turn, world, directory(0, false), PLAYER, INPUT, PROJECTED, false, PLAN, EARLY, invocation(false), script, 0));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, INPUT, PROJECTED, false, PLAN, EARLY, invocation(false), script, 0));
        reject(() -> replay(turn, world, dir, PLAYER, INPUT, PROJECTED, false, PLAN, NORMAL, invocation(false), script, 0));
        reject(() -> replay(turn, world, dir, PLAYER, INPUT, PROJECTED, false, PLAN, EARLY, invocation(true), script, 0));
        reject(() -> replay(turn, world, dir, PLAYER, INPUT, LATE, true, PLAN, EARLY, invocation(false), script, 0));
        reject(() -> replay(turn, world, dir, PLAYER, INPUT, PROJECTED, false, PLAN, EARLY, invocation(false),
                Collections.nCopies(513, new ReadInput()), 0));
    }

    private static void rewardSettlement() throws IOException {
        var rows = new ArrayList<String>();
        settle(rows, "unchanged", true, 3, true, null, Drops.NONE, false);
        settle(rows, "negative", true, 3, true, -4, Drops.NONE, false);
        settle(rows, "zero-not-edited", true, 0, false, -4, Drops.NONE, false);
        settle(rows, "same-xp", true, 3, true, 3, Drops.NONE, false);
        settle(rows, "suppressed-xp", false, 0, false, 7, Drops.NONE, false);
        settle(rows, "queued-xp-with-drops-off", false, 3, true, 7, Drops.NONE, false);
        settle(rows, "add-xp-when-enabled", true, 0, false, 7, Drops.NONE, false);
        settle(rows, "write-back", true, 3, true, null, Drops.PRESERVE, false);
        settle(rows, "clear-spill", true, 3, true, null, Drops.CLEAR, false);
        settle(rows, "clear-spill-with-drops-off", false, 3, true, null, Drops.CLEAR, false);
        settle(rows, "clear-empty", true, 3, false, null, Drops.CLEAR, false);
        settle(rows, "clear-empty-with-drops-off", false, 3, false, null, Drops.CLEAR, false);
        settle(rows, "clear-all", true, 3, true, 0, Drops.CLEAR, false);
        settle(rows, "cancelled", true, 3, true, 0, Drops.CLEAR, true);
        try (var in = CalciteV1BlockBreakTest.class.getResourceAsStream("/calcite/plugin/block-break-rewards-native.tsv")) {
            if (in == null) throw new AssertionError("missing native reward settlement");
            var nativeRows = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            if (!rows.equals(nativeRows)) throw new AssertionError("expected " + nativeRows + ", got " + rows);
        }
    }

    private static void settle(List<String> rows, String name, boolean enabled, int xp, boolean spill,
                               Integer proposed, Drops drop, boolean cancelled) {
        var input = new Input(INPUT.pos(), INPUT.state(), xp, spill ? List.of(new Stack("minecraft:apple", 2)) : List.of());
        var edits = settleRewards(input, enabled, cancelled,
                proposed == null ? OptionalInt.empty() : OptionalInt.of(proposed), drop);
        var amount = edits.map(RewardEdits::xp).orElse(OptionalInt.empty());
        boolean clear = edits.map(RewardEdits::clearSpills).orElse(false);
        if (edits.isPresent() && amount.isEmpty() && !clear) throw new AssertionError("no-op must not generate a receipt");
        rows.add(name + "\t" + (amount.isPresent() ? Integer.toString(amount.getAsInt()) : "-") + "\t" + (clear ? "0" : "-"));
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor, 30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }
    private static CalciteV1.Invocation invocation(boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, loading, 1, 0), 0, 1);
    }
    private static SetField field(String name, String value) {
        return new SetField(name, HexFormat.of().parseHex(value));
    }
    private static void checks(Outcome out, int... results) {
        if (out.observations().size() != results.length) throw new AssertionError("unexpected observation count");
        for (int i = 0; i < results.length; i++)
            if (out.observations().get(i).result() != results[i]) throw new AssertionError("unexpected status at " + i
                    + ": " + out.observations().get(i).result() + " != " + results[i]);
    }
    private static void wire(Outcome out, int step, String drops, String xp) {
        byte[] actual = out.observations().get(step).input();
        if (!Arrays.equals(HexFormat.of().parseHex(FRAME.formatted(drops, xp)), actual))
            throw new AssertionError(HexFormat.of().formatHex(actual));
    }
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid break transcript or owner accepted");
    }
}
