package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1InventoryClick.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;

public final class CalciteV1InventoryClickTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final long SEED = 0x0000_1234_ffff_fffeL;
    private static final long SNAPSHOT = 0x0580_1234_ffff_ffffL, OTHER = 0x0580_1235_0000_0000L;
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] SLOT = HEX.parseHex("0a030005636f756e74000000050800026964000f6d696e6563726166743a73746f6e6500");
    private static final byte[] WITH = HEX.parseHex("0a030006627574746f6e000000010a000763617272696564030005636f756e7400000003"
            + "0800026964000f6d696e6563726166743a73746f6e6500030006616374696f6e00000000030004736c6f74fffffc19040009696e76656e746f7279"
            + "05801234ffffffff040006706c61796572010000030000000800");
    private static final byte[] ABSENT = HEX.parseHex("0a030006627574746f6e00000001030006616374696f6e00000000030004736c6f74fffffc19"
            + "040009696e76656e746f727905801234ffffffff040006706c61796572010000030000000800");
    private static final CalciteV1EventRegistration.Plan PLAN = new CalciteV1EventRegistration.Plan("fixture", Map.of(19L, 10), 2);
    private CalciteV1InventoryClickTest() {}

    public static void main(String[] args) {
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
        System.out.println("CalciteV1InventoryClickTest: ok (native NBT and handles, snapshot bounds/capability, retain/retry, rollback)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var dir = directory(turn.actor(), false);
        byte[] slot = SLOT.clone();
        var stone = new Stack(slot);
        Arrays.fill(slot, (byte) 0); // mutation of the caller's source bytes cannot change the snapshot
        var carried = SLOT.clone();
        carried[12] = 3;
        var third = SLOT.clone();
        third[12] = 8;
        var slots = List.of(Optional.of(stone), Optional.<Stack>empty(), Optional.of(new Stack(third)));
        var with = new Input(-999, 1, Action.PICKUP, Optional.of(new Stack(carried)), slots);
        var without = new Input(-999, 1, Action.PICKUP, Optional.empty(), slots);
        var shortRead = probe(69, true, 0, 0, 400, 1);
        shortRead.memory()[400] = 0; // accessor doesn't expose the backing memory
        List<Probe> script = List.of(
                probe(6, false, 0, 256),
                probe(68, true, 0), probe(68, false, OTHER), probe(68, false, PLAYER),
                probe(69, true, 0, 1, 400, 16), probe(69, true, 0, 3, 400, 16),
                probe(69, true, 0, 0xffff_ffffL, 400, 16),
                probe(69, false, OTHER, 0, 700, 1), probe(69, false, PLAYER, 0, 700, 1),
                probe(69, false, OTHER, 0, 400, 16),
                probe(69, true, 0, 0x1_0000_0000L, 150, 64), shortRead,
                probe(135, false, 400, 1), probe(135, false, 150, 64), probe(135, false, 150, 64),
                probe(70, true, 0, 0xffff_ffffL, 0, 0), probe(70, true, 0, 0, 700, 1),
                probe(70, false, OTHER, 0, 0, 0), probe(70, false, PLAYER, 0, 700, 1),
                probe(69, true, 0, 0, 150, 64), field("carried"), field("missing"),
                probe(75, false, 2), probe(75, false, 1), probe(76, false));
        var plan = invocation(4, 1, false);
        for (int status : new int[]{0, -1}) {
            var out = replay(turn, world, dir, PLAYER, with, new SnapshotSequence(SEED), false, PLAN, NORMAL, plan, script, status);
            if (out.target() != 0x2_0000_0013L || out.snapshot() != SNAPSHOT || out.status() != status
                    || out.cancelled() != (status >= 0)) throw new AssertionError("snapshot, cancellation, or rollback mismatch");
            results(out, WITH.length, true, false);
            wire(WITH, out, 0, 0);
        }
        var observer = replay(turn, world, dir, PLAYER, without, new SnapshotSequence(SEED), false, PLAN, OBSERVE, plan, script, 0);
        if (observer.target() != 0x4_0000_0013L || observer.cancelled()) throw new AssertionError("observer wrote cancellation");
        results(observer, ABSENT.length, true, true);
        wire(ABSENT, observer, 0, 0);
        var unprivileged = replay(turn, world, dir, PLAYER, without, new SnapshotSequence(SEED), false, PLAN, NORMAL,
                invocation(0, 1, false), script, 0);
        results(unprivileged, ABSENT.length, false, false);

        var sequence = new SnapshotSequence(SEED);
        var first = replay(turn, world, dir, PLAYER, with, sequence, false, PLAN, NORMAL, plan, List.of(), 0);
        var next = replay(turn, world, dir, PLAYER, without, sequence, true, PLAN, NORMAL,
                invocation(4, 2, false), List.of(probe(68, false, first.snapshot()), probe(68, true, 0), probe(135, false, 0, 32)), 0);
        if (next.snapshot() != OTHER || !next.cancelled() || next.observations().get(0).result() != -3
                || next.observations().get(1).result() != 3 || next.observations().get(2).result() != -9)
            throw new AssertionError("borrowed snapshot or retention crossed calls");
        var wrap = replay(turn, world, dir, PLAYER, without, new SnapshotSequence(0x7f_ffff_ffff_ffffL), false, PLAN, NORMAL,
                plan, List.of(), 0);
        if (wrap.snapshot() != 0x0580_0000_0000_0000L) throw new AssertionError("snapshot wrap");

        try (var defaultCore = new CalciteV1Core(plan, "fixture", new byte[0])) {
            if (defaultCore.dispatch(68, plan.token(), new byte[0], SNAPSHOT) != CalciteV1.UNSUPPORTED
                    || defaultCore.dispatch(70, plan.token(), new byte[0], SNAPSHOT, 0, 0, 0) != CalciteV1.UNSUPPORTED)
                throw new AssertionError("default Core began offering inventory access");
        }
        reject(() -> replay(turn, world, directory(0, false), PLAYER, with, sequence, false, PLAN, NORMAL, plan, script, 0));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, with, sequence, false, PLAN, NORMAL, plan, script, 0));
        reject(() -> replay(turn, world, dir, PLAYER, with, sequence, false, PLAN, EARLY, plan, script, 0));
        reject(() -> replay(turn, world, dir, PLAYER, with, sequence, false, PLAN, NORMAL, invocation(4, 3, true), script, 0));
        reject(() -> replay(turn, world, dir, PLAYER, with, sequence, false, PLAN, NORMAL, plan,
                Collections.nCopies(513, probe(6, false, 0, 1)), 0));
        reject(() -> new Stack(Arrays.copyOf(SLOT, SLOT.length + 1)));
        reject(() -> new Stack(new byte[]{3, 0, 0, 0, 1}));
        reject(() -> probe(7, false, 0, 0));
    }

    private static void results(Outcome out, int size, boolean capability, boolean observer) {
        int n = SLOT.length;
        int[] expected = {size, 3, -3, -2, 0, -1, -1, -1, -2, -3, n, n, n, n, -9, capability ? -10 : -7,
                capability ? -1 : -7, capability ? -3 : -7, capability ? -2 : -7,
                n, -10, -9, -1, observer ? -10 : 0, observer ? 0 : 1};
        for (int i = 0; i < expected.length; i++)
            if (out.observations().get(i).result() != expected[i]) throw new AssertionError("status mismatch at " + i + ": "
                    + out.observations().get(i).result() + " != " + expected[i]);
        for (int index : new int[]{4, 11, 12})
            if (out.observations().get(index).memory()[400] != 90) throw new AssertionError("short/empty read overwrote memory");
        for (int index : new int[]{10, 13, 19}) wire(SLOT, out, index, 150);
    }

    private static Probe probe(int id, boolean self, long... args) {
        byte[] bytes = new byte[512];
        Arrays.fill(bytes, (byte) 90);
        return new Probe(id, self, bytes, args);
    }

    private static Probe field(String name) {
        byte[] key = name.getBytes(StandardCharsets.UTF_8);
        return new Probe(77, false, key, 0, key.length, 0, 0);
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor, 30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }
    private static CalciteV1.Invocation invocation(long granted, int serial, boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, loading, serial, 0), granted, 1);
    }
    private static void wire(byte[] expected, Outcome out, int step, int offset) {
        byte[] observed = out.observations().get(step).memory();
        if (!Arrays.equals(expected, Arrays.copyOfRange(observed, offset, offset + expected.length)))
            throw new AssertionError("wire mismatch at " + step + ": " + HEX.formatHex(observed, offset, offset + expected.length));
    }
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid click transcript or owner accepted");
    }
}
