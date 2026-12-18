package calcite.world;

import java.util.Arrays;

public final class LightVolumeTest {
    private static final int AIR = 0, STONE = 1, TORCH = 4926, GLOWSTONE = 9099;
    private static final LightStates TABLE = LightStates.vanilla26_4_1();
    private static final int WIDTH = 32, DEPTH = 16, HEIGHT = 32;

    public static void main(String[] args) {
        equal(37840, TABLE.stateCount(), "pinned registry size");
        equal(0, TABLE.dampening(AIR), "air dampening");
        equal(15, TABLE.dampening(STONE), "stone dampening");
        equal(14, TABLE.emission(TORCH), "torch emission");
        equal(15, TABLE.emission(GLOWSTONE), "glowstone emission");
        if (TABLE.occluded(AIR, AIR, LightStates.DOWN)) throw new AssertionError("air is empty");

        int[] states = new int[WIDTH * HEIGHT * DEPTH];
        states[index(15, 16, 8)] = GLOWSTONE;
        states[index(5, 5, 5)] = TORCH;
        LightVolume initial = new LightVolume(WIDTH, HEIGHT, DEPTH, states, false, TABLE);
        equal(15, initial.blockLight(15, 16, 8), "glowstone source");
        equal(14, initial.blockLight(16, 16, 8), "propagation across chunk border");
        equal(13, initial.blockLight(16, 15, 8), "propagation across section border");
        equal(14, initial.blockLight(5, 5, 5), "torch source");
        equal(13, initial.blockLight(5, 6, 5), "torch neighbor");
        equal(0, initial.skyLight(20, 31, 8), "dimension with no sky");
        equal(14, initial.blockSection(16, 16, 0).get(0, 0, 8), "section snapshot ordering");

        Arrays.fill(states, AIR);
        for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++)
            states[index(x, 15, z)] = STONE;
        LightVolume roof = new LightVolume(WIDTH, HEIGHT, DEPTH, states, true, TABLE);
        equal(0, roof.blockLight(15, 16, 8), "removed emitter on recomputation");
        equal(15, roof.skyLight(15, 16, 8), "top above roof");
        equal(0, roof.skyLight(15, 15, 8), "opaque roof");
        equal(0, roof.skyLight(15, 14, 8), "closed cave");
        states[index(15, 15, 8)] = AIR;
        LightVolume opening = new LightVolume(WIDTH, HEIGHT, DEPTH, states, true, TABLE);
        equal(15, opening.skyLight(15, 0, 8), "vertical open shaft");
        equal(14, opening.skyLight(16, 0, 8), "ambient light across chunk border");
        equal(10, opening.skyLight(20, 3, 8), "diffuse skylight attenuation");
        equal(0, opening.skyLight(31, 0, 8), "source radius");
        equal(0, roof.skyLight(15, 0, 8), "snapshot unaffected by edits");
        System.out.println("LightVolumeTest: pinned state properties, emission, sky, cross-chunk/section spread, stable snapshots");
    }

    private static int index(int x, int y, int z) { return (y * DEPTH + z) * WIDTH + x; }
    private static void equal(int expected, int actual, String label) {
        if (expected != actual) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
