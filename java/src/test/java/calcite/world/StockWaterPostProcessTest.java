package calcite.world;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.FlowingFluid.Liquid;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StockWaterPostProcessTest {
    private static final int AIR = state("air"), WATER = state("water"), STONE = state("stone");
    private static final int DIRT = state("dirt"), GRASS = state("grass_block"), BEDROCK = state("bedrock");
    private static final int MAGMA = state("magma_block"), SOUL_SAND = state("soul_sand");
    private static final int DRAG = bubble(true), PUSH = bubble(false);
    private static final int FLOWING = FeatureFacts.property(WATER, "level", "1");
    record Edit(BlockPos at, int state, int flags) {}

    public static void main(String[] args) {
        // Replays the immediate water and magma cases in pinned src/test/flowing.calx::post_processed.
        var world = new ChunkWaterOwner();
        var source = new BlockPos(4, -60, 4);
        world.raw(source, WATER);
        expect(world.state(source.offset(1, 0, 0)), AIR);
        expect(StockWaterPostProcess.apply(world, source), true);
        expect(world.edits, spread(source));
        expect(world.state(source.offset(2, 0, 0)), AIR);

        var pos = new BlockPos(14, -60, 14);
        world.raw(pos.offset(0, -1, 0), MAGMA);
        world.raw(pos, WATER);
        world.raw(pos.offset(0, 1, 0), WATER);
        world.edits.clear();
        expect(StockWaterPostProcess.apply(world, pos), true);
        var want = new ArrayList<>(spread(pos));
        want.add(new Edit(pos, DRAG, 2));
        want.add(new Edit(pos.offset(0, 1, 0), DRAG, 2));
        expect(world.edits, want);
        expect(world.state(pos.offset(0, 2, 0)), AIR);

        // The source-derived no-change stop: do not overwrite water beyond an identical bubble.
        var taller = new ChunkWaterOwner();
        taller.raw(pos.offset(0, -1, 0), SOUL_SAND);
        taller.raw(pos, WATER);
        taller.raw(pos.offset(0, 1, 0), PUSH);
        taller.raw(pos.offset(0, 2, 0), WATER);
        expect(StockWaterPostProcess.apply(taller, pos), true);
        expect(taller.state(pos), PUSH);
        expect(taller.state(pos.offset(0, 2, 0)), WATER);
        var mark = pos.offset(1, 0, 0);
        expect(taller.state(mark), FLOWING);
        taller.edits.clear();
        expect(StockWaterPostProcess.apply(taller, mark), false);
        expect(StockWaterPostProcess.apply(taller, pos.offset(0, -1, 0)), false);
        expect(taller.edits, List.of());
        System.out.println("Stock marked water: immediate spread and ordered bubble writes match the pinned source fixture");
    }

    private static List<Edit> spread(BlockPos pos) {
        return List.of(new Edit(pos.offset(0, 0, -1), FLOWING, 3), new Edit(pos.offset(0, 0, 1), FLOWING, 3),
                new Edit(pos.offset(-1, 0, 0), FLOWING, 3), new Edit(pos.offset(1, 0, 0), FLOWING, 3));
    }

    private static int state(String name) { return SurfaceAssets.state("minecraft:" + name); }

    private static int bubble(boolean drag) {
        return SurfaceAssets.state(Map.of("id", "minecraft:bubble_column", "properties", Map.of("drag", Boolean.toString(drag))));
    }

    private static void expect(Object actual, Object expected) {
        if (!actual.equals(expected)) throw new AssertionError(actual + " != " + expected);
    }

    /** Restricted to one ordinary in-memory WorldChunk and the blocks used by these fixtures. */
    static final class ChunkWaterOwner implements StockWaterPostProcess.World {
        private final ChunkPos position;
        private final WorldChunk column;
        private final WorldLighting lighting;
        final List<Edit> edits = new ArrayList<>();

        ChunkWaterOwner() {
            this(new ChunkPos(0, 0), new WorldChunk(-64, 1, ChunkProperties.vanilla26_4_1()), null);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                column.setBlock(x, -64, z, BEDROCK);
                for (int y = -63; y < -61; y++) column.setBlock(x, y, z, DIRT);
                column.setBlock(x, -61, z, GRASS);
            }
        }

        ChunkWaterOwner(ChunkPos position, WorldChunk column, WorldLighting lighting) {
            this.position = position;
            this.column = column;
            this.lighting = lighting;
        }

        void raw(BlockPos pos, int state) { column.setBlock(pos.x() & 15, pos.y(), pos.z() & 15, state); }
        private boolean contains(BlockPos pos) { return pos.chunk().x() == position.x() && pos.chunk().z() == position.z(); }
        @Override public int state(BlockPos pos) {
            return contains(pos) ? column.block(pos.x() & 15, pos.y(), pos.z() & 15) : STONE;
        }
        @Override public boolean write(BlockPos pos, int state, int flags, int updateLimit) {
            expect(updateLimit, 512);
            if (!contains(pos)) return false;
            int old = lighting == null ? column.setBlock(pos.x() & 15, pos.y(), pos.z() & 15, state)
                    : lighting.editBlock(new calcite.world.BlockPos(pos.x(), pos.y(), pos.z()), state);
            if (old < 0) return false;
            edits.add(new Edit(pos, state, flags));
            return true;
        }

        @Override public Liquid liquid(int state) {
            if (state == PUSH || state == DRAG) return new Liquid(waterFluid(), 8, true);
            if (state < WATER || state > WATER + 15) return new Liquid(emptyFluid(), 0, false);
            int level = state - WATER;
            return new Liquid(waterFluid(), level >= 8 ? 8 : 8 - level, level == 0);
        }
        @Override public int emptyFluid() { return 0; }
        @Override public int waterFluid() { return 1; }
        @Override public int lavaFluid() { return 2; }
        @Override public int airState() { return AIR; }
        @Override public int stoneState() { return STONE; }
        @Override public int legacyLiquidState(int fluid, int level) {
            expect(fluid, waterFluid());
            return FeatureFacts.property(WATER, "level", Integer.toString(level));
        }
        @Override public boolean holdsFluid(int state) { return !solid(state); }
        @Override public boolean passesWall(Direction direction, BlockPos pos, int here, int there) {
            return !solid(here) && !solid(there);
        }
        @Override public boolean solid(int state) { return state != AIR && liquid(state).id() == emptyFluid(); }
        @Override public boolean waterType(int fluid) { return fluid == waterFluid(); }
        @Override public boolean convertsToSource(boolean lava) { return !lava; }
        @Override public boolean liquidBlock(int state) { return state >= WATER && state <= WATER + 15; }
        @Override public boolean air(int state) { return state == AIR; }
        @Override public boolean fastLava() { return false; }
        @Override public int nextInt(int bound) { throw unexpected(); }
        @Override public boolean fixedContainer(int state) { return false; }
        @Override public boolean liquidContainer(int state) { return false; }
        @Override public boolean waterloggable(int state) { return false; }
        @Override public boolean barrier(int state) { return false; }
        @Override public boolean doubleSlab(int state) { return false; }
        @Override public boolean waterlogged(int state) { return false; }
        @Override public boolean lit(int state) { return false; }
        @Override public boolean campfire(int state) { return false; }
        @Override public boolean candle(int state) { return false; }
        @Override public boolean driedGhast(int state) { return false; }
        @Override public int withWaterlogged(int state) { throw unexpected(); }
        @Override public int withoutLit(int state) { throw unexpected(); }
        @Override public void schedule(BlockPos pos, int fluid, int delay) { throw unexpected(); }
        @Override public void scheduleDefault(BlockPos pos, int fluid) { throw unexpected(); }
        @Override public void destroyWithDrops(BlockPos pos, int limit) { throw unexpected(); }
        @Override public void event(BlockPos pos, int id, int data) { throw unexpected(); }
        @Override public void sound(BlockPos pos, String id) { throw unexpected(); }
        @Override public void blockChanged(BlockPos pos) { throw unexpected(); }

        private AssertionError unexpected() { return new AssertionError("unexpected side effect for initial water pass"); }
    }
}
