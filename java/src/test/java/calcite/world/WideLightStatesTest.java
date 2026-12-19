package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;

public final class WideLightStatesTest {
    public static void main(String[] args) {
        var stock = LightStates.vanilla26_4_1();
        var chunkStock = ChunkProperties.vanilla26_4_1();
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        int glass = registry.decode(new StringTag("minecraft:glass"));
        int stairs = registry.decode(new StringTag("minecraft:oak_stairs"));
        int lamp = 65_536, opaque = 65_537, shaped = 65_538;

        var lightRows = new ArrayList<>(Collections.nCopies(lamp - stock.stateCount(),
                new LightStates.CustomState(glass, null, null)));
        lightRows.add(new LightStates.CustomState(glass, null, 13));
        lightRows.add(new LightStates.CustomState(glass, 15, null));
        lightRows.add(new LightStates.CustomState(stairs, null, null));
        var states = stock.withAppendedStates(lightRows);
        lightRows.clear();
        var props = chunkStock.withAppendedStates(Collections.nCopies(states.stateCount() - stock.stateCount(),
                new ChunkProperties.CustomState(false, false, false, false, true)));
        require(stock.stateCount() == 37_840 && states.stateCount() == 65_539, "registry widths");
        require(states.emission(lamp) == 13 && states.dampening(lamp) == stock.dampening(glass), "emission override");
        require(states.emission(opaque) == stock.emission(glass) && states.dampening(opaque) == 15, "opacity override");
        require(states.usesShape(shaped) && LightStateChanges.differ(states, shaped, stairs), "template shape flags");
        for (int direction = 0; direction < 6; direction++) {
            require(states.occluded(shaped, glass, direction) == states.occluded(stairs, glass, direction),
                    "template face in forward direction");
            require(states.occluded(glass, shaped, direction) == states.occluded(glass, stairs, direction),
                    "template face in reverse direction");
        }

        var center = new ChunkPos(0, 0);
        var columns = new HashMap<ChunkPos, WorldChunk>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            columns.put(new ChunkPos(x, z), new WorldChunk(0, 2, props));
        var source = new BlockPos(15, 8, 8);
        var adjacent = new BlockPos(16, 8, 8);
        columns.get(center).setBlock(source.x(), source.y(), source.z(), lamp);
        var light = WorldLighting.initializeFreshNeighborhood(center, columns, false, states);
        require(light.lightValue(false, source) == 0, "initialization does not propagate");
        light.propagateChunk(center);
        light.runLightUpdates();
        require(light.lightValue(false, source) == 13 && light.lightValue(false, adjacent) == 12,
                "wide state lights its neighbor");
        require(light.editBlock(source, opaque) == lamp, "edit preserves the old wide id");
        light.runLightUpdates();
        require(light.lightValue(false, source) == 0 && light.lightValue(false, adjacent) == 0,
                "wide state removal drains propagated light");
        require(columns.get(center).block(source.x(), source.y(), source.z()) == opaque, "replacement keeps wide id");
        try {
            light.editBlock(source, states.stateCount());
            throw new AssertionError("out-of-registry state accepted");
        } catch (IndexOutOfBoundsException expected) { }
        require(columns.get(center).block(source.x(), source.y(), source.z()) == opaque, "invalid edit is atomic");

        var sky = WorldLighting.initializeFreshNeighborhood(center, columns, true, states);
        sky.propagateChunk(center);
        sky.runLightUpdates();
        require(sky.lightValue(true, new BlockPos(15, 9, 8)) == 15 && sky.lightValue(true, source) == 0,
                "wide opacity stops direct sky light");
        require(sky.editBlock(source, lamp) == opaque, "sky edit preserves the old wide id");
        sky.runLightUpdates();
        require(sky.lightValue(true, source) == 15, "wide transparent replacement restores the sky column");
        try {
            WorldLighting.initializeFreshNeighborhood(center, columns, false, stock);
            throw new AssertionError("missing wide light rows accepted");
        } catch (IllegalArgumentException expected) { }
        System.out.println("wide light states: inherited faces, cross-chunk emission and sky edits");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
