package calcite.plugin;

import calcite.game.AuthoritativeMovement;
import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Fixed host-side script for the same scoped ABI boundary tested with the optional guest. */
public final class PreparedSlotAbiFixture {
    private static final String ID = "prepared-slot";
    private static final long WORLD = 0x0300_0001_0000_0000L;
    private final UUID expected;
    private int serial = 1;
    private final CalciteV1EventRegistration.ActiveBuiltIns hooks;
    private final ArrayList<String> observed = new ArrayList<>();

    public PreparedSlotAbiFixture(UUID expected) {
        this.expected = expected;
        var load = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, true, serial, 0);
        var plan = CalciteV1EventRegistration.lend(new CalciteV1.Invocation(load, 1, 1), ID,
                new CalciteV1EventRegistration.Binding(1, Map.of()), core -> {
                    equal(0, core.dispatch(74, load, new byte[Long.BYTES], 55, 1, 0));
                    return 0;
                }).plan().orElseThrow();
        hooks = CalciteV1EventRegistration.activeBuiltIns(List.of(plan), Set.of(ID));
    }

    public boolean veto(RegionScheduler.Turn<Void> turn, UUID profile, int entity,
                        AuthoritativeMovement.Snapshot current, int previous, int requested) {
        equal(expected, profile);
        equal(turn.actor(), turn.layout().regionOfPlayer(entity));
        long player = CalciteV1.Handle.make(1, entity, 1).raw();
        var position = current.position();
        var facing = current.facing();
        var row = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(player, "PreparedPlayer", profile),
                WORLD, position.x(), position.y(), position.z(), 0, 0,
                new CalciteV1PlayerView.WireName(new byte[0], 0), 0, turn.actor(), facing.yaw(), facing.pitch(), "", false);
        var directory = new CalciteV1PlayerView(List.of(row), List.of(), null, null, null, null);
        var ctx = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, ++serial, 0);
        return CalciteV1HotbarDispatch.cancelSelection(turn, new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0),
                directory, player, previous, requested, hooks, new CalciteV1.Invocation(ctx, 1, 1),
                (core, token, target, length) -> {
                    equal(55L, target);
                    byte[] input = new byte[length];
                    equal(length, core.dispatch(6, token, input, 0, length));
                    try {
                        var fields = ((NbtCodec.CompoundTag) NbtCodec.readNetwork(input)).children();
                        equal(Map.of("player", new NbtCodec.LongTag(player), "old_slot", new NbtCodec.IntTag(previous),
                                "new_slot", new NbtCodec.IntTag(requested)), fields);
                    } catch (IOException malformed) {
                        throw new AssertionError("bad selected slot frame", malformed);
                    }
                    observed.add(previous + ":" + requested);
                    if (requested == 8 || requested == 5) equal(0, core.dispatch(75, token, new byte[0], 1));
                    return requested == 5 ? -1 : 0; // A failed call cannot retain its proposed veto.
                });
    }

    public List<String> observed() { return List.copyOf(observed); }

    private static void equal(Object want, Object actual) {
        if (!java.util.Objects.equals(want, actual)) throw new AssertionError(want + " != " + actual);
    }
}
