package calcite.plugin;

import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.runtime.RegionScheduler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Fixed trusted subscriber; exercises the real ABI without an artifact loader. */
public final class PreparedPresenceAbiFixture {
    private static final String PLUGIN = "local-presence-fixture";
    private static final long WORLD = 0x0300_0001_0000_0000L, PLAYER = 0x0100_0003_0000_0008L;
    private static final byte[] FRAME = HexFormat.of().parseHex("0a040006706c61796572010000030000000800");
    private final CalciteV1EventRegistration.Plan subscriptions;
    private final UUID expected;
    private int serial = 1;

    public PreparedPresenceAbiFixture(UUID expected) {
        this.expected = expected;
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, true, serial, 0);
        subscriptions = CalciteV1EventRegistration.lend(new CalciteV1.Invocation(token, 1, 1), PLUGIN,
                new CalciteV1EventRegistration.Binding(1, Map.of()), core -> {
                    byte[] receipts = new byte[16];
                    eq(0, core.dispatch(74, token, receipts, 3, 1, 0));
                    eq(0, core.dispatch(74, token, receipts, 4, 1, 8));
                    return 0;
                }).plan().orElseThrow();
        eq(Map.of(3L, 2, 4L, 2), subscriptions.eventMasks());
    }

    public void observe(RegionScheduler.Turn<Void> turn, UUID profile, String name, int entity,
                        String world, Snapshot snapshot, boolean departing) {
        eq(expected, profile);
        eq(8, entity);
        eq("minecraft:overworld", world);
        eq(turn.actor(), turn.layout().regionOfPlayer(entity));
        var event = departing ? CalciteV1JoinQuit.Event.QUIT : CalciteV1JoinQuit.Event.JOIN;
        var route = CalciteV1EventRegistration.joinQuitRoutes(event, List.of(subscriptions)).getFirst();
        var position = snapshot.position();
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, name, profile),
                WORLD, position.x(), position.y(), position.z(), 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0),
                0, turn.actor(), snapshot.facing().yaw(), snapshot.facing().pitch(), "", departing);
        var directory = new CalciteV1PlayerView(List.of(player), List.of(), null, null, null, null);
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, ++serial, 0);
        var expired = CalciteV1JoinQuit.lend(turn, new CalciteV1ChunkView.World(WORLD, world, 0), directory,
                PLAYER, event, route.priority(), subscriptions.eventMasks().get((long) event.id), null,
                new CalciteV1.Invocation(token, 1, 1), route.plugin(), (call, core) -> {
                    eq(0, call.kind());
                    eq(route.target(), call.target());
                    eq(FRAME.length, call.inputLength());
                    var memory = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
                    eq(FRAME.length, core.dispatch(6, token, memory.array(), 0, FRAME.length));
                    eq(true, Arrays.equals(FRAME, Arrays.copyOf(memory.array(), FRAME.length)));
                    eq(1, core.dispatch(29, token, memory.array(), PLAYER)); // Still lent for the departure callback.
                    eq(departing ? -3 : 0, core.dispatch(38, token, memory.array(), PLAYER, 0));
                    if (!departing) eq(CalciteV1.Handle.make(9, 8, 3).raw(), memory.getLong(0));
                    eq(40, core.dispatch(31, token, memory.array(), PLAYER, 0, 40));
                    eq(WORLD, memory.getLong(0));
                    eq(position.x(), memory.getDouble(8));
                    eq(position.y(), memory.getDouble(16));
                    eq(position.z(), memory.getDouble(24));
                    eq(0, core.dispatch(76, token, memory.array()));
                    eq(-10, core.dispatch(75, token, memory.array(), 1));
                    return core;
                });
        eq(CalciteV1.STALE_CONTEXT, expired.dispatch(76, token, new byte[0]));
    }

    private static void eq(Object wanted, Object actual) {
        if (!java.util.Objects.equals(wanted, actual)) throw new AssertionError(wanted + " != " + actual);
    }
}
