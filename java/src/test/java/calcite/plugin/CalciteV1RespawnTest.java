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
import static calcite.plugin.CalciteV1Respawn.*;
import static calcite.plugin.CalciteV1Teleport.Destination;
import static calcite.plugin.CalciteV1Teleport.Point;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1RespawnTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, CURRENT = 0x0300_0001_0000_0000L;
    private static final long VANILLA = 0x0300_0001_0000_0002L, DYNAMIC = 0x0300_0002_0000_0009L;
    private static final Point MOVED = new Point(4.75, 70, -2.5), MIN = new Point(-30_000_000, -20_000_000, -30_000_000);
    private static final Destination ORIGINAL = new Destination(VANILLA, new Point(8.5, 64, -2.75));
    private static final String FRAME = "0a040005776f726c64%s09000261740600000003%s040006706c61796572010000030000000800";
    private static final String VANILLA_BITS = "0300000100000002", DYNAMIC_BITS = "0300000200000009";
    private static final String START_BITS = "40210000000000004050000000000000c006000000000000";
    private static final String MOVED_BITS = "40130000000000004051800000000000c004000000000000";
    private static final String MIN_BITS = "c17c9c3800000000c17312d000000000c17c9c3800000000";
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] BEFORE = frame(VANILLA_BITS, START_BITS);
    private static final CalciteV1EventRegistration.Plan PLAN = new CalciteV1EventRegistration.Plan("fixture", Map.of(9L, 10), 2);
    private static final CalciteV1WorldView WORLDS = new CalciteV1WorldView(List.of(
            new CalciteV1WorldView.Entry(0, CURRENT, "minecraft:overworld"),
            new CalciteV1WorldView.Entry(1, 0, ""),
            new CalciteV1WorldView.Entry(2, VANILLA, "fixture:spawn"),
            new CalciteV1WorldView.Entry(3, DYNAMIC, "fixture:dynamic")), Map.of(), null);
    private CalciteV1RespawnTest() {}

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
        System.out.println("CalciteV1RespawnTest: ok (noncancellation, exact NBT, strict world/coordinate checks, rollback and fallback)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(CURRENT, "minecraft:overworld", 0);
        var players = directory(turn.actor(), false);
        for (boolean published : new boolean[]{false, true}) {
            for (var priority : List.of(NORMAL, OBSERVE)) {
                for (int returned : new int[]{0, -1}) {
                    var out = replay(turn, world, players, PLAYER, ORIGINAL, published ? WORLDS : null, PLAN, priority,
                            invocation(false), script(), returned);
                    boolean observer = priority == OBSERVE;
                    boolean dynamic = published && !observer;
                    long candidate = dynamic ? DYNAMIC : VANILLA;
                    String worldWire = dynamic ? DYNAMIC_BITS : VANILLA_BITS;
                    var expected = returned >= 0 && !observer ? Optional.of(new Destination(candidate, MOVED)) : Optional.empty();
                    if (out.target() != ((observer ? 4L : 2L) << 32 | 9) || out.status() != returned || !out.proposed().equals(expected))
                        throw new AssertionError("respawn did not preserve committed destination");
                    int n = BEFORE.length, ok = observer ? -10 : 0, arg = observer ? -10 : -1,
                            bad = observer ? -10 : -2, stale = observer ? -10 : -3, layout = observer ? -10 : -14;
                    checks(out, n, -1, -10, -10, 0, -10, -9, arg, layout, arg, bad, stale, stale, stale,
                            observer ? -10 : published ? 0 : -3, n, arg, arg, arg, arg, ok, n, ok, n);
                    wire(out, 0, BEFORE);
                    wire(out, 15, frame(worldWire, START_BITS));
                    wire(out, 21, observer ? BEFORE : frame(worldWire, MIN_BITS));
                    wire(out, 23, observer ? BEFORE : frame(worldWire, MOVED_BITS));
                }
            }
        }
        var edited = replay(turn, world, players, PLAYER, ORIGINAL, WORLDS, PLAN, NORMAL, invocation(false), script(), 0);
        var proposed = new Destination(DYNAMIC, MOVED);
        if (!edited.resolveAfter(Set.of(VANILLA, DYNAMIC)).equals(proposed)
                || !edited.resolveAfter(Set.of(VANILLA)).equals(ORIGINAL))
            throw new AssertionError("world change after the callback did not fall back to vanilla");
        var builtin = replay(turn, world, players, PLAYER, ORIGINAL, WORLDS, PLAN, NORMAL, invocation(false),
                List.of(field("world", new LongTag(CURRENT))), 0);
        if (builtin.proposed().orElseThrow().world() != CURRENT || !builtin.proposed().orElseThrow().point().equals(ORIGINAL.point()))
            throw new AssertionError("published generation-1 world lost original location");
        var absent = new CalciteV1WorldView(null, Map.of(), null);
        var unavailable = replay(turn, world, players, PLAYER, ORIGINAL, absent, PLAN, NORMAL, invocation(false),
                List.of(field("world", new LongTag(DYNAMIC))), 0);
        checks(unavailable, -3);

        reject(() -> replay(turn, world, directory(0, false), PLAYER, ORIGINAL, WORLDS, PLAN, NORMAL, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, ORIGINAL, WORLDS, PLAN, NORMAL, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, players, PLAYER, ORIGINAL, WORLDS, PLAN, EARLY, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, players, PLAYER, ORIGINAL, WORLDS, PLAN, NORMAL, invocation(true), List.of(), 0));
        reject(() -> replay(turn, world, players, PLAYER, ORIGINAL, WORLDS, PLAN, NORMAL, invocation(false),
                Collections.nCopies(513, new ReadInput()), 0));
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                CURRENT, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor, 30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }
    private static CalciteV1.Invocation invocation(boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, loading, 1, 0), 0, 1);
    }
    private static List<Step> script() {
        return List.of(new ReadInput(), new SetCancelled(2), new SetCancelled(1), new SetCancelled(0), new ReadCancelled(),
                raw("player", ""), raw("to", ""), raw("world", ""), raw("world", "0400"), field("world", new IntTag(4)),
                field("world", new LongTag(PLAYER)), field("world", new LongTag(0x0300_0001_0000_0001L)),
                field("world", new LongTag(0x0300_0001_0000_0003L)), field("world", new LongTag(0x0300_0002_0000_000aL)),
                field("world", new LongTag(DYNAMIC)), new ReadInput(),
                field("at", vec(new Point(Double.NaN, 0, 0))), field("at", vec(new Point(30_000_000, 0, 0))),
                field("at", vec(new Point(0, 20_000_000, 0))), field("at", new ListTag(6, List.of(new DoubleTag(1), new DoubleTag(2)))),
                field("at", vec(MIN)), new ReadInput(), field("at", vec(MOVED)), new ReadInput());
    }
    private static ListTag vec(Point p) {
        return new ListTag(6, List.of(new DoubleTag(p.x()), new DoubleTag(p.y()), new DoubleTag(p.z())));
    }
    private static SetField raw(String name, String hex) { return new SetField(name, HEX.parseHex(hex)); }
    private static SetField field(String name, Tag value) {
        try { return new SetField(name, writeNetwork(value)); }
        catch (IOException e) { throw new AssertionError(e); }
    }
    private static byte[] frame(String world, String pos) { return HEX.parseHex(FRAME.formatted(world, pos)); }
    private static void checks(Outcome out, int... values) {
        if (out.observations().size() != values.length) throw new AssertionError("incorrect respawn trace length");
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
        throw new AssertionError("invalid respawn script or subject accepted");
    }
}
