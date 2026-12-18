package calcite.world;

import calcite.game.BlockPos;

import java.util.Objects;
import java.util.Optional;

/** Owner-confined post-light pass for marked, enclosed stock water sources. */
final class GeneratedWaterMarks {
    private static final int WATER = SurfaceAssets.state("minecraft:water"), AIR = SurfaceAssets.state("minecraft:air");
    private static final int STONE = SurfaceAssets.state("minecraft:stone"), DEEPSLATE = SurfaceAssets.state("minecraft:deepslate");
    private static final int MAGMA = SurfaceAssets.state("minecraft:magma_block"), SOUL_SAND = SurfaceAssets.state("minecraft:soul_sand");

    private final FeatureRegion.Decorated generated;
    private final WorldLighting light;
    private final StockWaterPostProcess.World owner;
    private int section, next;
    private boolean taken;

    GeneratedWaterMarks(FeatureRegion.Decorated generated, WorldLighting light, StockWaterPostProcess.World owner) {
        this.generated = Objects.requireNonNull(generated);
        this.light = Objects.requireNonNull(light);
        this.owner = Objects.requireNonNull(owner);
    }

    /** The owner reads this column and routes its writes through the same light service. */
    Optional<SavedChunkTicks.Queues> takeAfterMarks() {
        var terrain = generated.terrain();
        if (taken || !light.settledFreshCenter(terrain)) return Optional.empty();

        var marks = terrain.postProcessing();
        var at = terrain.position();
        while (section < marks.size()) {
            var ordered = marks.get(section);
            while (next < ordered.size()) {
                int packed = ordered.get(next);
                var pos = new BlockPos((at.x() << 4) + (packed & 15),
                        terrain.column().minY() + (section << 4) + ((packed >> 4) & 15),
                        (at.z() << 4) + ((packed >> 8) & 15));
                int expected = enclosedBubble(pos);
                var column = terrain.column();
                if (expected < 0 || state(column, pos) != WATER || !StockWaterPostProcess.apply(owner, pos)
                        || state(column, pos) != expected) return Optional.empty();
                next++;
            }
            section++;
            next = 0;
        }
        if (!light.settledFreshCenter(terrain)) return Optional.empty();
        taken = true;
        return Optional.of(generated.ticks());
    }

    private int enclosedBubble(BlockPos pos) {
        if (owner.state(pos) != WATER) return -1;
        int below = owner.state(pos.offset(0, -1, 0)), above = owner.state(pos.offset(0, 1, 0));
        if ((below != MAGMA && below != SOUL_SAND) || (above != AIR && !wall(above))
                || !wall(owner.state(pos.offset(-1, 0, 0))) || !wall(owner.state(pos.offset(1, 0, 0)))
                || !wall(owner.state(pos.offset(0, 0, -1))) || !wall(owner.state(pos.offset(0, 0, 1)))) return -1;
        return StockWaterPostProcess.bubbleFrom(below);
    }

    private static int state(WorldChunk column, BlockPos pos) {
        return column.block(pos.x() & 15, pos.y(), pos.z() & 15);
    }

    private static boolean wall(int state) { return state == STONE || state == DEEPSLATE; }
}
