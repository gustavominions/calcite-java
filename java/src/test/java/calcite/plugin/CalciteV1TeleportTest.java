package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;
import static calcite.plugin.CalciteV1Teleport.*;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1TeleportTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final long INITIAL = 0x0300_0001_0000_0002L, PROPOSED = 0x0300_0002_0000_0009L;
    private static final Point MOVED = new Point(4.75, 70, -2.5);
    private static final Destination ORIGINAL = new Destination(INITIAL, new Point(2.25, 70, 3.5));
    private static final Destination EDITED = new Destination(PROPOSED, MOVED);
    private static final String FRAME = "0a040008746f5f776f726c64%s03000563617573650000000209000466726f6d"
            + "0600000003bfd000000000000040500000000000004006000000000000090002746f0600000003%s040006706c61796572010000030000000800";
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] BEFORE = HEX.parseHex(FRAME.formatted("0300000100000002", "40020000000000004051800000000000400c000000000000"));
    private static final byte[] POS_ONLY = HEX.parseHex(FRAME.formatted("0300000100000002", "40130000000000004051800000000000c004000000000000"));
    private static final byte[] AFTER = HEX.parseHex(FRAME.formatted("0300000200000009", "40130000000000004051800000000000c004000000000000"));
    private static final byte[] TYPE_ONLY = HEX.parseHex(FRAME.formatted("0100000300000008", "417c9c3800000000c0340000000000003ff0000000000000"));
    private static final CalciteV1EventRegistration.Plan PLAN = new CalciteV1EventRegistration.Plan("fixture", Map.of(7L, 10), 2);
    private CalciteV1TeleportTest() {}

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
        System.out.println("CalciteV1TeleportTest: ok (typed wire proposal, real owner, observer, rollback, separate live-world resolution)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var dir = directory(turn.actor(), false);
        for (var priority : List.of(NORMAL, OBSERVE)) {
            for (boolean initial : new boolean[]{false, true}) {
                for (int status : new int[]{0, -1}) {
                    var outcome = replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, initial, PLAN, priority, invocation(false),
                            script(initial), status);
                    boolean observe = priority == OBSERVE;
                    boolean staged = observe ? initial : !initial;
                    long target = ((observe ? 4L : 2L) << 32) | 7;
                    if (outcome.status() != status || outcome.target() != target
                            || outcome.cancelled() != (status < 0 ? initial : staged))
                        throw new AssertionError("teleport outcome flags");
                    var candidate = status >= 0 && !observe ? Optional.of(EDITED) : Optional.empty();
                    if (!candidate.equals(outcome.proposed())) throw new AssertionError("teleport effects committed incorrectly");
                    int n = BEFORE.length, ok = observe ? -10 : 0, arg = observe ? -10 : -1, layout = observe ? -10 : -14;
                    checks(outcome, n, initial ? 1 : 0, -10, -10, -10, -9, arg, layout, arg, arg, arg, layout,
                            n, ok, n, ok, ok, n, ok, ok, n, -1, ok, staged ? 1 : 0);
                    wire(outcome, 0, BEFORE);
                    wire(outcome, 12, BEFORE);
                    wire(outcome, 14, observe ? BEFORE : POS_ONLY);
                    wire(outcome, 17, observe ? BEFORE : TYPE_ONLY);
                    wire(outcome, 20, observe ? BEFORE : AFTER);
                }
            }
        }

        var noEdit = replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                invocation(false), List.of(), 0);
        if (!noEdit.resolveAfter(true, Set.of()).orElseThrow().equals(ORIGINAL) || noEdit.resolveAfter(false, Set.of()).isPresent())
            throw new AssertionError("original pass-through or liveness");
        var edited = replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                invocation(false), List.of(field("to", vec(MOVED)), field("to_world", new LongTag(PROPOSED))), 0);
        if (!edited.resolveAfter(true, Set.of(INITIAL, PROPOSED)).orElseThrow().equals(EDITED)
                || edited.resolveAfter(true, Set.of(INITIAL)).isPresent() || edited.resolveAfter(false, Set.of(PROPOSED)).isPresent())
            throw new AssertionError("active comparison of edited destination");
        var cancelled = replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                invocation(false), List.of(new SetCancelled(1), field("to_world", new LongTag(PROPOSED))), 0);
        if (cancelled.resolveAfter(true, Set.of(PROPOSED)).isPresent()) throw new AssertionError("a veto still resolved");

        for (Point outside : List.of(new Point(30_000_000, 0, 0), new Point(0, 20_000_000, 0),
                new Point(0, 0, 30_000_000), new Point(-30_000_001, 0, 0), new Point(Double.NaN, 0, 0))) {
            var typed = replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                    invocation(false), List.of(field("to", vec(outside))), 0);
            if (typed.proposed().isEmpty() || typed.observations().getFirst().result() != 0
                    || typed.resolveAfter(true, Set.of(INITIAL)).isPresent())
                throw new AssertionError("ABI shape and downstream validation were mixed");
        }
        var minimum = new Point(-30_000_000, -20_000_000, -30_000_000);
        var edge = replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                invocation(false), List.of(field("to", vec(minimum))), 0);
        if (!edge.resolveAfter(true, Set.of(INITIAL)).orElseThrow().point().equals(minimum))
            throw new AssertionError("lower inclusive world bound");
        for (var raw : List.of(PLAYER, 0x0300000300000009L)) {
            var wrong = replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                    invocation(false), List.of(field("to_world", new LongTag(raw))), 0);
            if (wrong.observations().getFirst().result() != 0 || wrong.resolveAfter(true, Set.of(raw)).isPresent())
                throw new AssertionError("foreign/malformed world handle escaped post-check");
        }

        reject(() -> replay(turn, world, directory(0, false), PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL,
                invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, EARLY, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL, invocation(true), List.of(), 0));
        reject(() -> replay(turn, world, dir, PLAYER, ORIGINAL, Cause.PORTAL, false, PLAN, NORMAL, invocation(false),
                Collections.nCopies(513, new ReadInput()), 0));
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor, 30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }
    private static CalciteV1.Invocation invocation(boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, loading, 1, 0), 0, 1);
    }
    private static List<Step> script(boolean initial) {
        return List.of(new ReadInput(), new ReadCancelled(), raw("player", ""), raw("from", ""), raw("cause", ""), raw("world", ""),
                raw("to", ""), raw("to", "090600"), field("to", new ListTag(6, List.of(new DoubleTag(1), new DoubleTag(2)))),
                field("to", new IntArrayTag(new int[]{1, 2, 3})), field("to_world", new IntTag(5)), raw("to_world", "04000000000000000100"),
                new ReadInput(), field("to", vec(MOVED)), new ReadInput(), field("to_world", new LongTag(PLAYER)),
                field("to", vec(new Point(30_000_000, -20, 1))), new ReadInput(), field("to_world", new LongTag(PROPOSED)),
                field("to", vec(MOVED)), new ReadInput(), new SetCancelled(2), new SetCancelled(initial ? 0 : 1), new ReadCancelled());
    }
    private static ListTag vec(Point p) {
        return new ListTag(6, List.of(new DoubleTag(p.x()), new DoubleTag(p.y()), new DoubleTag(p.z())));
    }
    private static SetField raw(String name, String hex) { return new SetField(name, HEX.parseHex(hex)); }
    private static SetField field(String name, Tag value) {
        try { return new SetField(name, writeNetwork(value)); }
        catch (IOException e) { throw new AssertionError(e); }
    }
    private static void checks(Outcome out, int... values) {
        if (out.observations().size() != values.length) throw new AssertionError("incorrect trace length");
        for (int i = 0; i < values.length; i++)
            if (out.observations().get(i).result() != values[i]) throw new AssertionError("status at " + i
                    + ": " + out.observations().get(i).result() + " != " + values[i]);
    }
    private static void wire(Outcome out, int index, byte[] expected) {
        byte[] actual = out.observations().get(index).input();
        if (!Arrays.equals(actual, expected)) throw new AssertionError("frame mismatch at " + index + ": " + HEX.formatHex(actual));
    }
    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid teleport transcript/subject accepted");
    }

}
