package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.world.BlockPos;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1BlockPlacement.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;

public final class CalciteV1BlockPlacementTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final String FRAME = "0a0b0003706f7300000003ffffffff00000040000000030b0007616761696e737400000003ffffffff0000003f"
            + "000000030300057374617465%s040006706c61796572010000030000000800";
    private static final int FRAME_BYTES = 79;
    private static final Input INPUT = new Input(new BlockPos(-1, 64, 3), new BlockPos(-1, 63, 3), 352);
    private static final CalciteV1EventRegistration.Plan PLAN = new CalciteV1EventRegistration.Plan("fixture", Map.of(15L, 9), 2);
    private CalciteV1BlockPlacementTest() {}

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
        System.out.println("CalciteV1BlockPlacementTest: ok (native frames, typed proposal, observer, rollback and owner)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var directory = directory(turn.actor(), false);
        byte[] onWire = {3, -1, -1, -1, -1};
        var high = new SetField("state", onWire);
        Arrays.fill(onWire, (byte) 0); // the trusted script cannot change after staging
        high.value()[1] = 0;

        List<Step> steps = List.of(new ReadInput(), new ReadCancelled(),
                field("pos"), field("against"), field("player"), field("missing"), field("state"),
                field("state", 1, 7), field("state", 3, 0), field("state", 3, 0, 0, 0, 2, 0),
                new ReadInput(), field("state", 3, 0, 0, 0, 5), new ReadInput(),
                high, new ReadInput(), new SetCancelled(2), new SetCancelled(1), new ReadCancelled());
        for (int returned : new int[]{0, -1}) {
            var out = replay(turn, world, directory, PLAYER, INPUT, false, PLAN, EARLY, invocation(false), steps, returned);
            if (out.status() != returned || out.target() != 0x1_0000_000fL || out.cancelled() != (returned >= 0))
                throw new AssertionError("incorrect target/rollback/cancellation");
            if (returned < 0 ? out.replacement().isPresent() : out.replacement().orElseThrow() != 0xffff_ffffL)
                throw new AssertionError("unsigned state lost or transaction did not roll back");
            var observed = out.observations();
            wire("00000160", observed.get(0).input());
            wire("00000160", observed.get(10).input());
            wire("00000005", observed.get(12).input());
            wire("ffffffff", observed.get(14).input());
            check(observed, 0, FRAME_BYTES, 0, -10, -10, -10, -9, -1, -1, -14, -14, FRAME_BYTES, 0, FRAME_BYTES, 0, FRAME_BYTES, -1, 0, 1);
        }
        var observedOnly = replay(turn, world, directory, PLAYER, INPUT, false, PLAN, OBSERVE, invocation(false), steps, 0);
        if (observedOnly.target() != 0x4_0000_000fL || observedOnly.cancelled() || observedOnly.replacement().isPresent())
            throw new AssertionError("observer published a change");
        wire("00000160", observedOnly.observations().get(14).input());
        check(observedOnly.observations(), 0, FRAME_BYTES, 0, -10, -10, -10, -9, -10, -10, -10, -10,
                FRAME_BYTES, -10, FRAME_BYTES, -10, FRAME_BYTES, -1, -10, 0);

        var lonePlan = new CalciteV1EventRegistration.Plan("fixture", Map.of(15L, 1), 1);
        var clear = replay(turn, world, directory, PLAYER, INPUT, true, lonePlan, EARLY, invocation(false),
                List.of(new ReadCancelled(), new SetCancelled(0), new ReadCancelled(), field("state", 3, 0, 0, 1, 96)), 1);
        if (clear.target() != 15 || clear.cancelled() || clear.replacement().orElseThrow() != 352)
            throw new AssertionError("un-cancel or an explicit same-state proposal was lost");
        check(clear.observations(), 0, 1, 0, 0, 0);
        var failedClear = replay(turn, world, directory, PLAYER, INPUT, true, lonePlan, EARLY, invocation(false),
                List.of(new SetCancelled(0)), -1);
        if (!failedClear.cancelled()) throw new AssertionError("negative result published an un-cancel");

        reject(() -> replay(turn, world, directory(0, false), PLAYER, INPUT, false, PLAN, EARLY, invocation(false), steps, 0));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, INPUT, false, PLAN, EARLY, invocation(false), steps, 0));
        reject(() -> replay(turn, world, directory, PLAYER, INPUT, false, PLAN, NORMAL, invocation(false), steps, 0));
        reject(() -> replay(turn, world, directory, PLAYER, INPUT, false, PLAN, EARLY, invocation(true), steps, 0));
        reject(() -> replay(turn, world, directory, PLAYER, INPUT, false, PLAN, EARLY, invocation(false),
                Collections.nCopies(1025, new ReadInput()), 0));
        reject(() -> new Input(INPUT.pos(), INPUT.against(), -1));
        reject(() -> new Input(INPUT.pos(), INPUT.against(), 1L << 32));
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor, 30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }
    private static CalciteV1.Invocation invocation(boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, loading, 1, 0), 0, 1);
    }
    private static SetField field(String name, int... bytes) {
        var values = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) values[i] = (byte) bytes[i];
        return new SetField(name, values);
    }
    private static void check(List<Observation> actual, int start, int... results) {
        for (int i = 0; i < results.length; i++)
            if (actual.get(start + i).result() != results[i]) throw new AssertionError("unexpected status at " + (start + i)
                    + ": " + actual.get(start + i).result());
    }
    private static void wire(String stateBits, byte[] actual) {
        if (!Arrays.equals(HexFormat.of().parseHex(FRAME.formatted(stateBits)), actual))
            throw new AssertionError(HexFormat.of().formatHex(actual));
    }
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid placement script/snapshot accepted");
    }
}
