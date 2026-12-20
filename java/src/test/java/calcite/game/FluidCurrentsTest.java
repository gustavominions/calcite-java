package calcite.game;

import calcite.game.FlowingFluid.Direction;
import calcite.game.FlowingFluid.Liquid;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class FluidCurrentsTest {
    private static final int AIR = 0, STONE = -1, WATER = 1, FALLING = 9;
    private static final BlockPos ORIGIN = new BlockPos(0, 1, 0);

    public static void main(String[] args) {
        scaledEyes();
        noReadsInDryChunks();
        flowingVector();
        impulse();
    }

    // Upstream src/test/living.calx, eyes_scaled: three-deep water, different player scales.
    private static void scaledEyes() {
        var grid = new Grid();
        grid.states.put(ORIGIN, WATER);
        grid.states.put(ORIGIN.offset(0, 1, 0), WATER);
        grid.states.put(ORIGIN.offset(0, 2, 0), WATER);
        var feet = new Vec3(.5, 1, .5);
        checkEyes(grid, feet, PlayerPose.STANDING, 1, true);
        checkEyes(grid, feet, PlayerPose.STANDING, 3, false);
        checkEyes(grid, feet, PlayerPose.CROUCHING, 2, true);
        equal(1 + (double) (1.62F * 3F), feet.y() + PlayerPose.STANDING.eyeHeight(3), "eye height rounded as original");
        grid.states.put(ORIGIN.offset(0, 3, 0), STONE);
        equal(1F, FluidCurrents.cameraHeight(grid, ORIGIN.offset(0, 2, 0), new Liquid(WATER, 8, true)), "sturdy roof");
    }

    private static void checkEyes(Grid grid, Vec3 feet, PlayerPose pose, float scale, boolean expected) {
        var sampled = pose.eyeBlockSample(feet, scale);
        var eyes = new FluidCurrents.Eyes((int) sampled.x(), sampled.y(), (int) sampled.z());
        var fluids = FluidCurrents.at(grid, pose.box(feet, scale), false, eyes);
        equal(expected, fluids.waterEyes(), "scaled eyes in water");
        equal(expected, fluids.swimmableEyes(), "scaled eyes in swimmable fluid");
        equal(true, fluids.waterDepth() > 0, "feet in water");
        equal(true, fluids.swimmable(), "swimmable");
    }

    // Upstream src/test/living.calx, dry_sections: the narrow phase may not read absent sections.
    private static void noReadsInDryChunks() {
        var grid = new Grid();
        grid.fluidSections = false;
        var feet = new Vec3(15.9, 1, .2);
        var box = PlayerPose.STANDING.box(feet, 1);
        var dry = FluidCurrents.at(grid, box, false, new FluidCurrents.Eyes(15, 2.62, 0));
        equal(false, dry.any(), "empty sections");
        equal(0, grid.reads, "no block reads in empty sections");
        grid.fluidSections = true;
        grid.missingX = 1;
        equal(false, FluidCurrents.at(grid, box, false, null).any(), "missing adjacent chunk");
        equal(0, grid.reads, "no block reads when a nearby chunk is missing");
    }

    private static void flowingVector() {
        var grid = new Grid();
        grid.states.put(ORIGIN, WATER);
        grid.states.put(Direction.EAST.move(ORIGIN), 4);
        equal(new Vec3(1, 0, 0), FluidCurrents.flow(grid, ORIGIN, new Liquid(WATER, 8, true)), "eastward current");
        grid.states.clear();
        grid.states.put(ORIGIN, FALLING);
        grid.states.put(Direction.WEST.move(ORIGIN), STONE);
        equal(new Vec3(0, -1, 0), FluidCurrents.flow(grid, ORIGIN, new Liquid(WATER, 8, false)), "downward current at stone");
    }

    private static void impulse() {
        var flow = new FluidCurrents.Current(new Vec3(1, 0, 0), 4);
        equal(new Vec3(.01, 0, 0), flow.impulse(.01, false), "full normal for a nonplayer");
        equal(new Vec3(.0025, 0, 0), flow.impulse(.01, true), "average for player");
        equal(new Vec3(.0045000000000000005, 0, 0), flow.push(.01, true, new Vec3(0, 0, 0)), "minimum shared impulse");
        equal(new Vec3(.0125, 0, 0), flow.push(.01, true, new Vec3(.01, 0, 0)), "no boost when already moving");
    }

    private static final class Grid implements FluidCurrents.Blocks {
        private final Map<BlockPos,Integer> states = new HashMap<>();
        private boolean fluidSections = true;
        private int missingX = Integer.MIN_VALUE, reads;

        @Override public int emptyFluid() { return AIR; }
        @Override public int state(BlockPos pos) { reads++; return states.getOrDefault(pos, AIR); }
        @Override public Liquid fluid(int state) {
            if (state == WATER) return new Liquid(WATER, 8, true);
            if (state == FALLING) return new Liquid(WATER, 8, false);
            if (state > 1 && state < 8) return new Liquid(WATER, state, false);
            return new Liquid(AIR, 0, false);
        }
        @Override public boolean loaded(int chunkX, int chunkZ, int yMin) { return chunkX != missingX; }
        @Override public boolean hasFluidSections(int chunkX, int chunkZ, int yMin, int yMax) { return fluidSections; }
        @Override public boolean water(int fluid) { return fluid == WATER; }
        @Override public boolean lava(int fluid) { return false; }
        @Override public boolean swimmable(int fluid) { return water(fluid); }
        @Override public boolean fluidFlowBlocker(int state) { return state == STONE; }
        @Override public boolean ice(int state) { return false; }
        @Override public boolean sturdy(int state, BlockPos pos, Direction direction) { return state == STONE; }
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
