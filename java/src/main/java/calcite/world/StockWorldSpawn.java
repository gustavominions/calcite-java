package calcite.world;

import java.io.IOException;
import java.util.List;

/** Initial global spawn selection for the pinned stock noise generator. */
public final class StockWorldSpawn {
    @FunctionalInterface public interface Columns { WorldChunk load(ChunkPos pos) throws IOException; }
    private record Best(int x, int z, long fitness) {}
    private StockWorldSpawn() {}

    /** Match the climate fitness and two radial searches used by NoiseSpawnFinder. */
    public static ChunkPos origin(String settings, long seed) {
        var targets = SpawnClimateTargets.forSettings(settings);
        if (targets.isEmpty()) return new ChunkPos(0, 0);
        var router = new ClimateRouter(settings, seed);
        var context = router.context();
        Best best = new Best(0, 0, fitness(router, context, targets, 0, 0));
        best = radial(router, context, targets, best, 2048F, 512F);
        best = radial(router, context, targets, best, 512F, 32F);
        return new ChunkPos(best.x() >> 4, best.z() >> 4);
    }

    private static Best radial(ClimateRouter router, ClimateRouter.Context context,
            List<List<SpawnClimateTargets.Range>> targets, Best from, float most, float step) {
        Best best = from;
        float angle = 0F;
        for (float radius = step; radius <= most;) {
            int x = from.x() + (int)(Math.sin(angle) * radius);
            int z = from.z() + (int)(Math.cos(angle) * radius);
            long fitness = fitness(router, context, targets, x, z);
            if (fitness < best.fitness()) best = new Best(x, z, fitness);
            angle += step / radius;
            if ((double)angle > Math.PI * 2) { angle = 0F; radius += step; }
        }
        return best;
    }

    private static long fitness(ClimateRouter router, ClimateRouter.Context context,
            List<List<SpawnClimateTargets.Range>> targets, int x, int z) {
        var climate = router.atBlock(context, (x >> 2) << 2, 0, (z >> 2) << 2);
        long least = Long.MAX_VALUE;
        for (var point : targets) {
            long fit = 0;
            for (var range : point) {
                long d = range.distance(climate);
                fit += d * d;
            }
            least = Math.min(least, fit);
        }
        return least * (2048L * 2048L) + (long)x * x + (long)z * z;
    }

    /** The source examines one vertical column of the uniform adjusted flat world. */
    static BlockPos uniformFlat(FlatWorldSettings flat, NoiseTerrain.Level level) {
        var chunk = new WorldChunk(level.minY(), level.height() / 16, ChunkProperties.vanilla26_4_1());
        var layers = flat.adjustedLayers();
        for (int i = 0; i < Math.min(layers.length, level.height()); i++)
            if (layers[i] != 0) chunk.setBlock(0, level.minY() + i, 0, layers[i]);
        var terrain = new SpawnTerrain((x, z) -> x == 0 && z == 0 ? chunk : null);
        return terrain.respawnPosition(0, 0).orElse(new BlockPos(8, flat.spawnHeight(level), 8));
    }

    /** Search the 11 by 11 chunk spiral, requesting each full column only as needed. */
    public static BlockPos select(ChunkPos origin, Columns columns) throws IOException {
        return select(origin, columns, 64);
    }

    static BlockPos select(ChunkPos origin, Columns columns, int fallbackY) throws IOException {
        int x = 0, z = 0, dx = 0, dz = -1;
        for (int i = 0; i < 121; i++) {
            if (x >= -5 && x <= 5 && z >= -5 && z <= 5) {
                var at = new ChunkPos(origin.x() + x, origin.z() + z);
                var chunk = columns.load(at);
                var terrain = new SpawnTerrain((cx, cz) -> cx == at.x() && cz == at.z() ? chunk : null);
                for (int bx = at.x() << 4; bx < (at.x() << 4) + 16; bx++)
                    for (int bz = at.z() << 4; bz < (at.z() << 4) + 16; bz++) {
                        var found = terrain.respawnPosition(bx, bz);
                        if (found.isPresent()) return found.orElseThrow();
                    }
            }
            if (x == z || (x < 0 && x == -z) || (x > 0 && x == 1 - z)) {
                int previous = dx; dx = -dz; dz = previous;
            }
            x += dx; z += dz;
        }
        return new BlockPos((origin.x() << 4) + 8, fallbackY, (origin.z() << 4) + 8);
    }
}
