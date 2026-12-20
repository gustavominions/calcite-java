package calcite.world;

// FarmlandBlock.randomTick from pinned Calcite world/random_ticks.calx (MIT).

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;

/** A farmland random tick after the caller has selected a block. */
final class VanillaFarmlandTick {
    /** Dirt conversion also requires pushing entities up and posting BLOCK_CHANGE. */
    record Result(int state, int updateFlags, boolean turnToDirt) {}

    private static final int[] MOISTURE = new int[8];
    private static final Map<Integer, Integer> STATES;
    private static final int DIRT;

    static {
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var states = new HashMap<Integer, Integer>();
        for (int moisture = 0; moisture <= 7; moisture++) {
            int state = registry.decode(new CompoundTag(Map.of(
                    "id", new StringTag("minecraft:farmland"),
                    "properties", new CompoundTag(Map.of("moisture", new StringTag(Integer.toString(moisture)))))));
            MOISTURE[moisture] = state;
            states.put(state, moisture);
        }
        STATES = Map.copyOf(states);
        DIRT = registry.decode(new StringTag("minecraft:dirt"));
    }

    private VanillaFarmlandTick() {}

    /** The predicates test fluid in a state and the maintains_farmland block tag respectively. */
    static Result tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                       IntPredicate water, IntPredicate maintainsFarmland, BooleanSupplier rainingAbove) {
        Integer moisture = STATES.get(state);
        if (moisture == null) return new Result(state, 0, false);
        boolean wet = nearWater(pos, blocks, water) || rainingAbove.getAsBoolean();
        if (wet) return moisture < 7 ? new Result(MOISTURE[7], 2, false) : new Result(state, 0, false);
        if (moisture > 0) return new Result(MOISTURE[moisture - 1], 2, false);
        if (maintainsFarmland.test(blocks.applyAsInt(new BlockPos(pos.x(), pos.y() + 1, pos.z()))))
            return new Result(state, 0, false);
        return new Result(DIRT, 3, true);
    }

    private static boolean nearWater(BlockPos pos, ToIntFunction<BlockPos> blocks, IntPredicate water) {
        for (int dx = -4; dx <= 4; dx++) for (int dy = 0; dy <= 1; dy++) for (int dz = -4; dz <= 4; dz++) {
            int state = blocks.applyAsInt(new BlockPos(pos.x() + dx, pos.y() + dy, pos.z() + dz));
            if (water.test(state)) return true;
        }
        return false;
    }
}
