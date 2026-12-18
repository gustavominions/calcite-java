package calcite.world;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid;

import java.util.Map;

/** One marked full water source, using the pinned stock bubble-column tags. */
public final class StockWaterPostProcess {
    private static final int WATER = SurfaceAssets.state("minecraft:water");
    private static final int SOUL_SAND = SurfaceAssets.state("minecraft:soul_sand");
    private static final int MAGMA = SurfaceAssets.state("minecraft:magma_block");
    private static final int PUSH = bubble(false), DRAG = bubble(true);

    private StockWaterPostProcess() {}

    public interface World extends FlowingFluid.World {
        /** Ordinary bounded block write: false if it did not take effect. */
        boolean write(BlockPos pos, int state, int flags, int updateLimit);

        @Override default void set(BlockPos pos, int state, int flags, int updateLimit) {
            write(pos, state, flags, updateLimit);
        }
    }

    /** Returns false without effects for marks outside the stock full-source case. */
    public static boolean apply(World world, BlockPos pos) {
        int before = world.state(pos);
        if (before != WATER) return false;
        int water = world.waterFluid();
        var source = world.liquid(before);
        if (source.id() != water || !source.source() || source.amount() != 8)
            throw new IllegalArgumentException("the owner does not expose the stock water source");

        // FluidState.tick runs first; LiquidBlock.tick still uses the original state.
        FlowingFluid.tick(world, water, pos);
        int column = bubbleFrom(world.state(pos.offset(0, -1, 0)));
        if (column >= 0 && canOccupy(world.state(pos))) {
            world.write(pos, column, 2, FlowingFluid.UPDATE_LIMIT);
            for (var above = pos.offset(0, 1, 0); canOccupy(world.state(above)); above = above.offset(0, 1, 0)) {
                if (!world.write(above, column, 2, FlowingFluid.UPDATE_LIMIT)) break;
            }
        }
        return true;
    }

    static int bubbleFrom(int below) {
        return below == PUSH || below == DRAG ? below
                : below == SOUL_SAND ? PUSH : below == MAGMA ? DRAG : -1;
    }

    private static boolean canOccupy(int state) { return state == WATER || state == PUSH || state == DRAG; }

    private static int bubble(boolean drag) {
        return SurfaceAssets.state(Map.of("id", "minecraft:bubble_column", "properties", Map.of("drag", Boolean.toString(drag))));
    }
}
