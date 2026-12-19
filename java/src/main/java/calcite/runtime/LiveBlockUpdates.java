package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.NeighborUpdates;
import calcite.game.RedstoneOrientation;
import calcite.game.SignalQueries;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.LiveChunkEditor;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

/** Neighbor notifications and scheduled redstone updates on the live block owner. */
public final class LiveBlockUpdates implements NeighborUpdates.World, SignalQueries.World {
    /** Block registry IDs used by the saved tick codec. */
    public interface BlockIds { int id(String name); }
    private record State(String name, Map<String,String> properties) {}
    private final LivePlayWorld world;
    private final BlockIds ids;
    private final LiveFluidWorld fluids;
    private final VanillaWorldRegistries registry = VanillaWorldRegistries.v26_4_1();
    private final Map<Integer, State> descriptions = new HashMap<>();
    private final NeighborUpdates neighbors;
    private final SignalQueries signals;

    public LiveBlockUpdates(LivePlayWorld world, BlockIds ids, LiveFluidWorld fluids, int maxUpdates) {
        this.world = Objects.requireNonNull(world); this.ids = Objects.requireNonNull(ids);
        this.fluids = Objects.requireNonNull(fluids);
        neighbors = new NeighborUpdates(this, maxUpdates); signals = new SignalQueries(this);
    }
    private State describe(int state) {
        return descriptions.computeIfAbsent(state, id -> {
            String text = registry.commandText(id);
            int start = text.indexOf('[');
            String name = text.substring(0, start < 0 ? text.length() : start);
            var properties = new HashMap<String,String>();
            if (start >= 0) for (String part : text.substring(start + 1, text.length() - 1).split(",")) {
                int split = part.indexOf('=');
                if (split > 0) properties.put(part.substring(0, split), part.substring(split + 1));
            }
            return new State(name, Map.copyOf(properties));
        });
    }
    private String name(int state) { return describe(state).name(); }
    private String prop(int state, String key) { return describe(state).properties().get(key); }
    private boolean is(int state, String name) { return name(state).equals("minecraft:" + name); }
    private boolean flag(int state, String key) { return "true".equals(prop(state, key)); }
    private int with(int state, String key, String value) {
        var properties = new HashMap<>(describe(state).properties());
        if (!properties.containsKey(key)) return state;
        properties.put(key, value);
        var tags = new HashMap<String,calcite.wire.NbtCodec.Tag>();
        properties.forEach((k,v) -> tags.put(k, new StringTag(v)));
        return registry.blockStates().decode(new CompoundTag(Map.of("id", new StringTag(name(state)),
                "properties", new CompoundTag(tags))));
    }
    @Override public OptionalInt state(BlockPos pos) { return world.state(pos); }
    private int read(BlockPos pos) { return state(pos).orElse(0); }
    private void set(BlockPos pos, int state) {
        try { world.replace(pos, state); } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    private int blockKind(int state) { return ids.id(name(state)); }

    /** Invoke after each committed edit, including player and fluid edits. */
    public void changed(LiveChunkEditor.Edit edit) {
        var packed = calcite.world.BlockPos.unpack(edit.block().packedPosition());
        var pos = new BlockPos(packed.x(), packed.y(), packed.z());
        neighbors.around(pos, blockKind(edit.block().stateId()), pos, null, null);
        for (var d : Direction.values()) neighbors.shape(d.move(pos), d.opposite(), edit.block().stateId(), 3, 511);
    }
    /** Called after the ordinary use gate and reach checks. */
    public boolean useLever(BlockPos pos) {
        var current = state(pos);
        if (current.isEmpty() || !is(current.getAsInt(), "lever")) return false;
        int s = current.getAsInt();
        try { return world.replace(pos, with(s, "powered", Boolean.toString(!flag(s, "powered")))).isPresent(); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    @Override public boolean needsNeighbor(int s) {
        return is(s,"redstone_lamp") || is(s,"redstone_wire") || is(s,"repeater")
                || is(s,"redstone_torch") || is(s,"redstone_wall_torch")
                || name(s).endsWith("copper_bulb");
    }
    @Override public boolean needsShape(int s) { return fluids.liquid(s).id() != 0; }
    @Override public boolean experimental() { return false; }
    @Override public RedstoneOrientation initial(Direction front) { return null; }
    @Override public void shape(int s, BlockPos pos, Direction direction, int neighbor, int flags, int limit) {
        int fluid = fluids.liquid(s).id();
        if (fluid != 0) fluids.scheduleDefault(pos, fluid);
    }
    @Override public void neighbor(int s, BlockPos pos, int source, BlockPos origin, boolean moved,
                                   RedstoneOrientation orientation) {
        boolean powered = signals.hasNeighbor(pos, true);
        if (is(s, "redstone_lamp")) {
            if (powered && !flag(s,"lit")) set(pos, with(s,"lit","true"));
            else if (!powered && flag(s,"lit")) world.scheduleBlock(blockKind(s), pos, 4, 0);
        } else if (name(s).endsWith("copper_bulb")) {
            if (powered != flag(s,"powered")) {
                int next = with(s,"powered",Boolean.toString(powered));
                if (powered) next = with(next,"lit",Boolean.toString(!flag(s,"lit")));
                set(pos, next);
            }
        } else if (is(s, "redstone_wire")) {
            int power = wireStrength(pos);
            if (power != wirePower(s)) set(pos, with(s,"power",Integer.toString(power)));
        } else if (is(s,"repeater") || is(s,"redstone_torch") || is(s,"redstone_wall_torch")) {
            world.scheduleBlock(blockKind(s), pos, is(s,"repeater") ? delay(s) : 2, 0);
        }
    }
    /** Dispatch after the scheduled kind has been checked against the current block. */
    public void tick(int kind, BlockPos pos) {
        var current = state(pos);
        if (current.isEmpty()) return;
        int s = current.getAsInt();
        if (blockKind(s) != kind) return;
        if (is(s,"redstone_lamp")) {
            if (flag(s,"lit") && !signals.hasNeighbor(pos,true)) set(pos,with(s,"lit","false"));
        } else if (is(s,"repeater")) {
            Direction facing = facing(s);
            if (facing == null || signals.repeaterLocked(pos, facing)) return;
            boolean input = signals.signal(facing.move(pos), facing, true) > 0;
            if (input != flag(s,"powered")) {
                set(pos, with(s,"powered",Boolean.toString(input)));
                if (!input && flag(s,"powered")) return;
                if (input) world.scheduleBlock(kind, pos, delay(s), 0);
            }
        } else if (is(s,"redstone_torch") || is(s,"redstone_wall_torch")) {
            boolean off = signals.signal(Direction.DOWN.move(pos), Direction.DOWN, true) > 0;
            if (flag(s,"lit") == off) set(pos, with(s,"lit",Boolean.toString(!off)));
        }
    }
    private int delay(int s) {
        try { return Integer.parseInt(Objects.requireNonNullElse(prop(s,"delay"),"1")) * 2; }
        catch (NumberFormatException invalid) { return 2; }
    }
    private Direction facing(int s) {
        String facing = prop(s,"facing");
        if (facing == null) return null;
        return switch (facing) {
            case "north" -> Direction.NORTH; case "south" -> Direction.SOUTH;
            case "west" -> Direction.WEST; case "east" -> Direction.EAST;
            case "up" -> Direction.UP; case "down" -> Direction.DOWN; default -> null;
        };
    }
    private int wireStrength(BlockPos pos) {
        int direct = 0, wire = 0;
        for (var d : Direction.values()) {
            var at = d.move(pos);
            direct = Math.max(direct, signals.signal(at, d, false));
            wire = Math.max(wire, wirePower(read(at)) - 1);
        }
        return Math.clamp(Math.max(direct, wire), 0, 15);
    }
    @Override public SignalQueries.Kind kind(int s) {
        if (is(s,"redstone_block")) return SignalQueries.Kind.BLOCK;
        if (is(s,"redstone_wire")) return SignalQueries.Kind.WIRE;
        if (is(s,"repeater")) return SignalQueries.Kind.REPEATER;
        if (is(s,"comparator")) return SignalQueries.Kind.COMPARATOR;
        return SignalQueries.Kind.OTHER;
    }
    @Override public boolean conductor(int s, BlockPos pos) {
        // Stock opaque full blocks conduct strong signals.
        return fluids.solid(s) && !fluids.liquidBlock(s) && !is(s,"redstone_wire");
    }
    @Override public boolean source(int s) {
        return is(s,"redstone_block") || is(s,"redstone_wire") || is(s,"lever") || is(s,"repeater")
                || is(s,"redstone_torch") || is(s,"redstone_wall_torch");
    }
    @Override public int weak(int s, BlockPos pos, Direction d, boolean wires) {
        if (is(s,"redstone_block")) return 15;
        if (is(s,"lever")) return flag(s,"powered") ? 15 : 0;
        if (is(s,"redstone_wire")) return wires ? wirePower(s) : 0;
        if (is(s,"repeater")) return flag(s,"powered") && facing(s) == d ? 15 : 0;
        if (is(s,"redstone_torch") || is(s,"redstone_wall_torch"))
            return flag(s,"lit") && d != Direction.UP ? 15 : 0;
        return 0;
    }
    @Override public int strong(int s, BlockPos pos, Direction d, boolean wires) {
        if (is(s,"repeater")) return weak(s,pos,d,wires);
        if (is(s,"lever") && flag(s,"powered")) return 15;
        if ((is(s,"redstone_torch") || is(s,"redstone_wall_torch")) && d == Direction.DOWN && flag(s,"lit")) return 15;
        return is(s,"redstone_wire") && wires ? wirePower(s) : 0;
    }
    @Override public int wirePower(int s) {
        if (!is(s,"redstone_wire")) return 0;
        return Integer.parseInt(Objects.requireNonNullElse(prop(s,"power"),"0"));
    }
}
