package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.world.BlockPos;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1ItemUse.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;

public final class CalciteV1ItemUseTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] APPLE = HEX.parseHex("0a030005636f756e74000000020800026964000f6d696e6563726166743a6170706c6500");
    private static final byte[] CLICK = HEX.parseHex("0a03000466616365000000050a00046974656d030005636f756e74000000020800026964"
            + "000f6d696e6563726166743a6170706c65000b0003706f7300000003fffffffe0000004000000003040006706c617965720100000300000008"
            + "03000468616e640000000100");
    private static final byte[] BARE = HEX.parseHex("0a03000466616365000000050b0003706f7300000003fffffffe0000004000000003"
            + "040006706c61796572010000030000000803000468616e640000000100");
    private static final byte[] CONSUME = HEX.parseHex("0a0a00046974656d030005636f756e74000000020800026964000f6d696e656372616674"
            + "3a6170706c6500040006706c61796572010000030000000800");
    private static final BlockPos POS = new BlockPos(-2, 64, 3);
    private static final CalciteV1EventRegistration.Plan PLAN = new CalciteV1EventRegistration.Plan("fixture", Map.of(12L, 10, 18L, 10), 4);
    private CalciteV1ItemUseTest() {}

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
        System.out.println("CalciteV1ItemUseTest: ok (three native frames, schema, owner, observer, cancel/uncancel and rollback)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var dir = directory(turn.actor(), false);
        var bytes = APPLE.clone();
        var item = new CalciteV1ItemSnapshot(bytes);
        Arrays.fill(bytes, (byte) 0); // trusted snapshot must be detached from the preparer's buffer
        Input clicked = new Interaction(POS, Face.EAST, Hand.OFF, Optional.of(item));
        Input noHeld = new Interaction(POS, Face.EAST, Hand.OFF, Optional.empty());
        Input consumed = new Consumption(item);
        for (Input input : List.of(clicked, noHeld, consumed)) {
            byte[] expected = input == clicked ? CLICK : input == noHeld ? BARE : CONSUME;
            int event = input == consumed ? 18 : 12;
            for (var priority : List.of(NORMAL, OBSERVE)) {
                for (boolean initial : new boolean[]{false, true}) {
                    for (int status : new int[]{0, -1}) {
                        var out = replay(turn, world, dir, PLAYER, input, initial, PLAN, priority, invocation(false),
                                script(initial), status);
                        long wanted = ((priority == OBSERVE ? 4L : 2L) << 32) | event;
                        boolean staged = priority == OBSERVE ? initial : !initial;
                        if (out.target() != wanted || out.status() != status || out.cancelled() != (status < 0 ? initial : staged))
                            throw new AssertionError("wrong use target or detached cancellation effect");
                        int known = input == consumed ? -9 : -10;
                        checks(out, expected.length, initial ? 1 : 0, -10, -10, known, known, known,
                                -9, -1, priority == OBSERVE ? -10 : 0, staged ? 1 : 0, expected.length);
                        wire(out, 0, expected);
                        wire(out, 11, expected);
                    }
                }
            }
        }
        var consumeOnly = new CalciteV1EventRegistration.Plan("fixture", Map.of(18L, 2), 1);
        var routed = replay(turn, world, dir, PLAYER, consumed, false, consumeOnly, NORMAL, invocation(false), List.of(), 0);
        if (routed.target() != 18) throw new AssertionError("single-priority target must not be tagged");
        reject(() -> replay(turn, world, dir, PLAYER, clicked, false, consumeOnly, NORMAL, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, dir, PLAYER, clicked, false, PLAN, EARLY, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, directory(0, false), PLAYER, clicked, false, PLAN, NORMAL, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, clicked, false, PLAN, NORMAL, invocation(false), List.of(), 0));
        reject(() -> replay(turn, world, dir, PLAYER, clicked, false, PLAN, NORMAL, invocation(true), List.of(), 0));
        var net = new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.NET, false, 3, 0), 0, 1);
        reject(() -> replay(turn, world, dir, PLAYER, clicked, false, PLAN, NORMAL, net, List.of(), 0));
        reject(() -> replay(turn, world, dir, PLAYER, clicked, false, PLAN, NORMAL, invocation(false),
                Collections.nCopies(513, new ReadInput()), 0));
        reject(() -> new CalciteV1ItemSnapshot(new byte[]{3,0,0,0,1}));
        reject(() -> new CalciteV1ItemSnapshot(Arrays.copyOf(APPLE, APPLE.length + 1)));
    }

    private static List<Step> script(boolean initial) {
        return List.of(new ReadInput(), new ReadCancelled(),
                new ProbeImmutableField("player"), new ProbeImmutableField("item"), new ProbeImmutableField("hand"),
                new ProbeImmutableField("face"), new ProbeImmutableField("pos"), new ProbeImmutableField("missing"),
                new SetCancelled(2), new SetCancelled(initial ? 0 : 1), new ReadCancelled(), new ReadInput());
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor, 30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }
    private static CalciteV1.Invocation invocation(boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, loading, 1, 0), 0, 1);
    }
    private static void checks(Outcome out, int... values) {
        if (out.observations().size() != values.length) throw new AssertionError("unexpected observation count");
        for (int i = 0; i < values.length; i++)
            if (out.observations().get(i).result() != values[i]) throw new AssertionError("status at " + i
                    + ": " + out.observations().get(i).result() + " != " + values[i]);
    }
    private static void wire(Outcome out, int step, byte[] expected) {
        byte[] actual = out.observations().get(step).input();
        if (!Arrays.equals(actual, expected)) throw new AssertionError("unexpected frame at " + step + ": " + HEX.formatHex(actual));
    }
    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid use owner, route or payload accepted");
    }
}
