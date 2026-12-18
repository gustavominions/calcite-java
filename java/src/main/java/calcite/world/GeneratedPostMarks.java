package calcite.world;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid;

import java.util.Objects;
import java.util.Optional;

/** Owner-confined post-light pass for the supported stock mark slices. */
final class GeneratedPostMarks {
    private static final int POST_SHAPE_FLAGS = 276;
    private static final int WATER = SurfaceAssets.state("minecraft:water"), AIR = SurfaceAssets.state("minecraft:air");
    private static final int STONE = SurfaceAssets.state("minecraft:stone"), DEEPSLATE = SurfaceAssets.state("minecraft:deepslate");
    private static final int MAGMA = SurfaceAssets.state("minecraft:magma_block"), SOUL_SAND = SurfaceAssets.state("minecraft:soul_sand");

    static final class Pending {
        private final ChunkPos position;
        private final SavedChunkTicks.Queues ticks;
        private boolean claimed;

        private Pending(ChunkPos position, SavedChunkTicks.Queues ticks) {
            this.position = position;
            this.ticks = ticks;
        }

        ChunkPos position() { return position; }
        SavedChunkTicks.Queues ticks() { return ticks; }

        synchronized boolean claim() {
            if (claimed) return false;
            claimed = true;
            return true;
        }
    }

    private final FeatureRegion.Decorated generated;
    private final WorldLighting light;
    private final StockWaterPostProcess.World owner;
    private final FeatureFacts facts;
    private int section, next;
    private boolean taken;

    GeneratedPostMarks(FeatureRegion.Decorated generated, WorldLighting light, StockWaterPostProcess.World owner,
                       FeatureFacts facts) {
        this.generated = Objects.requireNonNull(generated);
        this.light = Objects.requireNonNull(light);
        this.owner = Objects.requireNonNull(owner);
        this.facts = Objects.requireNonNull(facts);
    }

    private GeneratedPostMarks(FeatureRegion.Decorated generated, WorldLighting light) {
        this.generated = generated;
        this.light = light;
        owner = null;
        facts = null;
    }

    static Optional<GeneratedPostMarks> withoutMarks(FeatureRegion.Decorated generated, WorldLighting light) {
        if (generated.terrain().postProcessing().stream().anyMatch(marks -> !marks.isEmpty())) return Optional.empty();
        return Optional.of(new GeneratedPostMarks(generated, light));
    }

    /** The owner reads this column and routes its writes through the same light service. */
    Optional<Pending> takeAfterMarks() {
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
                if (!apply(terrain.column(), pos)) return Optional.empty();
                next++;
            }
            section++;
            next = 0;
        }
        if (!light.settledFreshCenter(terrain)) return Optional.empty();
        taken = true;
        return Optional.of(new Pending(at, generated.ticks()));
    }

    private boolean apply(WorldChunk column, BlockPos pos) {
        int before = state(column, pos);
        if (owner.state(pos) != before) return false;
        if (StockMushroomPostProcess.isMushroom(before)) {
            var support = pos.offset(0, -1, 0);
            int below = state(column, support);
            if (owner.state(support) != below) return false;
            return applyShape(column, pos, before, StockMushroomPostProcess.after(facts, before, below));
        }
        if (StockSnowyPostProcess.supports(facts, before)) {
            var cover = pos.offset(0, 1, 0);
            int above = state(column, cover);
            if (owner.state(cover) != above) return false;
            return applyShape(column, pos, before, StockSnowyPostProcess.after(facts, before, above));
        }
        int expected = enclosedBubble(pos);
        return expected >= 0 && before == WATER && StockWaterPostProcess.apply(owner, pos)
                && state(column, pos) == expected;
    }

    private boolean applyShape(WorldChunk column, BlockPos pos, int before, int after) {
        if (after < 0) return false;
        if (before != after && !owner.write(pos, after, POST_SHAPE_FLAGS, FlowingFluid.UPDATE_LIMIT)) return false;
        return state(column, pos) == after;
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
