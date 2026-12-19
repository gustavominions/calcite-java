package calcite.world;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.IntPredicate;

/** Flat terrain layers before feature/structure decoration, from worldgen/flat_gen.calx. */
public final class FlatTerrain {
    private final int minY, height;
    private final int[] terrain;
    private final int surfaceY, oceanFloorY;

    public FlatTerrain(int minY, int height, int[] layers, IntPredicate blocksMotion, IntPredicate oceanFloor) {
        this(minY, height, layers, blocksMotion, oceanFloor, state -> state != 0);
    }

    FlatTerrain(int minY, int height, int[] layers, IntPredicate blocksMotion, IntPredicate oceanFloor,
                IntPredicate worldSurface) {
        if (height <= 0 || height > 4096 || (height & 15) != 0 || (minY & 15) != 0)
            throw new IllegalArgumentException("invalid section-aligned dimension height");
        Math.addExact(minY, height);
        Objects.requireNonNull(layers, "layers");
        Objects.requireNonNull(oceanFloor, "oceanFloor");
        Objects.requireNonNull(worldSurface, "worldSurface");
        this.minY = minY; this.height = height;
        blocksMotion = Objects.requireNonNull(blocksMotion, "blocksMotion");
        terrain = new int[height];
        int sy = minY, ofy = minY;
        for (int i = 0; i < Math.min(layers.length, height); i++) {
            int state = layers[i];
            if (state < 0) throw new IllegalArgumentException("negative block registry ID");
            // Non-motion-blocking layers are deferred to fill_layer in the decoration phase.
            if (state != 0 && blocksMotion.test(state)) {
                terrain[i] = state;
                if (worldSurface.test(state)) sy = minY + i + 1;
                if (oceanFloor.test(state)) ofy = minY + i + 1;
            }
        }
        this.surfaceY = sy; this.oceanFloorY = ofy;
    }

    public int state(int x, int y, int z) {
        Objects.checkIndex(x, 16); Objects.checkIndex(z, 16);
        if (y < minY || y >= minY + height) return 0;
        return terrain[y - minY];
    }
    public PackedPalette section(int sectionY) {
        int base = sectionY - (minY >> 4);
        Objects.checkIndex(base, height >> 4);
        int[] cells = new int[4096];
        for (int y = 0; y < 16; y++) Arrays.fill(cells, y << 8, (y + 1) << 8, terrain[(base << 4) + y]);
        return PackedPalette.blocks(cells);
    }
    boolean hasWideStates() {
        for (int state : terrain) if (state > 0xffff) return true;
        return false;
    }

    NoiseTerrain.Chunk filled() {
        int[] states = new int[height << 8];
        for (int y = 0; y < height; y++) Arrays.fill(states, y << 8, (y + 1) << 8, terrain[y]);
        var floor = new int[256];
        var surface = new int[256];
        Arrays.fill(floor, oceanFloorY);
        Arrays.fill(surface, surfaceY);
        return new NoiseTerrain.Chunk(new NoiseTerrain.Level(minY, height), states, floor, surface,
                Collections.nCopies(height >> 4, List.of()));
    }
    NoiseTerrain.Column column() {
        return new NoiseTerrain.Column(minY,terrain.clone(),oceanFloorY,surfaceY);
    }

    public int worldSurface() { return surfaceY; }
    public int oceanFloor() { return oceanFloorY; }
}
