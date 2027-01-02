package calcite.world;

import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/** Dispatch an already selected crop or farmland random tick. */
public final class VanillaRandomBlockTick {
    public record Result(int state, int flags, boolean turnToDirt) {}

    // The pinned maintains_farmland block tag, including its fence_gates reference.
    private static final Set<String> MAINTAINS = Set.of(
            "minecraft:pumpkin_stem", "minecraft:attached_pumpkin_stem", "minecraft:melon_stem",
            "minecraft:attached_melon_stem", "minecraft:beetroots", "minecraft:carrots", "minecraft:potatoes",
            "minecraft:torchflower_crop", "minecraft:torchflower", "minecraft:pitcher_crop", "minecraft:wheat",
            "minecraft:moving_piston");
    private static final VanillaWorldRegistries REGISTRY = VanillaWorldRegistries.v26_4_1();

    private VanillaRandomBlockTick() {}

    public static boolean maintainsFarmland(int state) {
        String name = REGISTRY.blockAt(state).name();
        return MAINTAINS.contains(name) || name.startsWith("minecraft:") && name.endsWith("_fence_gate");
    }

    /** Selected stock crop-only continuation, shared with the actual held
     * random-tick owner. The caller still owns brightness, neighborhood,
     * the level random cursor and every physical edit. */
    public static int cropNext(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                              IntSupplier brightness, IntUnaryOperator random) {
        return VanillaCropTick.nextState(state,pos,blocks,brightness,random);
    }

    /** The water predicate includes waterlogged and other water-containing blocks. */
    public static Result tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks, IntPredicate water,
                              BooleanSupplier rainingAbove, IntSupplier brightness, IntUnaryOperator random) {
        var farmland = VanillaFarmlandTick.tick(state, pos, blocks, water,
                VanillaRandomBlockTick::maintainsFarmland, rainingAbove);
        if (farmland.updateFlags() != 0)
            return new Result(farmland.state(), farmland.updateFlags(), farmland.turnToDirt());
        int next = VanillaCropTick.nextState(state, pos, blocks, brightness, random);
        return new Result(next, next == state ? 0 : 2, false);
    }
}
