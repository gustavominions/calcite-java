package calcite.world;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static calcite.world.WorldChunk.Heightmap.*;

public final class WideFlatHandoffTest {
    public static void main(String[] args) throws Exception {
        var stock = ChunkProperties.vanilla26_4_1();
        var level = new NoiseTerrain.Level(-64, 32);
        var center = new ChunkPos(0, 0);
        var plains = new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES, stock.biomeCount(), stock.plainsBiome());
        var neighborhood = new HashMap<ChunkPos, List<RuntimePalette>>();
        for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++)
            neighborhood.put(new ChunkPos(x, z), List.of(plains, plains));

        var solid = new ChunkProperties.CustomState(false, false, false, false, true);
        var wet = new ChunkProperties.CustomState(false, false, true, true, false);
        var deferred = new ChunkProperties.CustomState(false, false, false, false, false);
        List<String> expectedRows;
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                WideFlatHandoffTest.class.getResourceAsStream("wide-flat-handoff.txt")), StandardCharsets.US_ASCII))) {
            expectedRows = in.lines().toList();
        }
        if (expectedRows.size() != 6) throw new AssertionError("missing wide handoff reference rows");
        for (int profile = 0; profile < 6; profile++) {
            var extra = new ArrayList<>(Collections.nCopies(65_538 - stock.stateCount(), solid));
            if (profile == 1) extra.set(extra.size() - 2, wet);
            extra.set(extra.size() - 1, deferred);
            var props = stock.withAppendedStates(extra);
            int[] layers;
            if (profile == 2) {
                layers = new int[32];
                java.util.Arrays.fill(layers, 65_536);
            } else {
                layers = new int[18];
                layers[0] = 1;
                layers[15] = 65_535;
                layers[16] = 65_536;
                layers[17] = 65_537;
            }
            if (profile >= 3) {
                int kinds = profile == 3 ? 8 : profile == 4 ? 9 : 16;
                for (int y = 0; y < 16; y++) layers[y] = 65_520 + y % kinds;
            }
            var handoff = TerrainHandoff.assembleFlat(center, level, layers, 0, neighborhood, props);
            var chunk = handoff.column();
            if (handoff.noiseBiomes().size() != 2 || !handoff.postProcessing().equals(List.of(List.of(), List.of())))
                throw new AssertionError("unlit flat handoff metadata");
            for (int y = -64; y < -32; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int expected = y + 64 < layers.length ? layers[y + 64] : 0;
                if (expected == 65_537) expected = 0;
                if (chunk.block(x, y, z) != expected || chunk.biome(x, y, z) != stock.plainsBiome())
                    throw new AssertionError("state/biome at " + x + " " + y + " " + z);
            }
            var expectedCounts = profile == 1 ? new WorldChunk.Counts(256, 0, 256, 256)
                    : new WorldChunk.Counts(profile == 2 ? 4096 : 256, 0, 0, 0);
            if (!chunk.counts(1).equals(expectedCounts))
                throw new AssertionError("wide upper section counts: " + chunk.counts(1));
            var digest = MessageDigest.getInstance("SHA-256");
            String hash = HexFormat.of().formatHex(digest.digest(chunk.writePacketSections()));
            String row = String.format(Locale.ROOT, "%d %d %d %d %d %d %d %d %d %d %d %d %s",
                    profile, chunk.block(0, -64, 0), chunk.block(15, -49, 15), chunk.block(0, -48, 0),
                    chunk.block(15, -47, 15), chunk.biome(0, -48, 0), chunk.height(WORLD_SURFACE_WG, 15, 15),
                    chunk.height(OCEAN_FLOOR_WG, 15, 15), chunk.height(WORLD_SURFACE, 15, 15),
                    chunk.height(OCEAN_FLOOR, 15, 15), chunk.height(MOTION_BLOCKING, 15, 15),
                    chunk.height(MOTION_BLOCKING_NO_LEAVES, 15, 15), hash);
            if (!expectedRows.get(profile).equals(row)) throw new AssertionError("native wide handoff: " + row);

            var nine = new HashMap<ChunkPos, WorldChunk>();
            neighborhood.keySet().forEach(pos -> nine.put(pos, chunk));
            refuses("stock lighting needs a stock block registry",
                    () -> WorldLighting.initializeFreshNeighborhood(center, nine, true));
            refuses("flat layer state outside block registry",
                    () -> TerrainHandoff.assembleFlat(center, level, new int[]{65_538}, 0, neighborhood, props));
        }
        if (stock.stateCount() != 37_840 || stock.withAppendedStates(List.of()) != stock)
            throw new AssertionError("stock registry mutated");
        System.out.println("WideFlatHandoffTest: six native section hashes, block and biome columns, all heightmaps, and stock light refusal");
    }

    private static void refuses(String message, Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            if (message.equals(expected.getMessage())) return;
            throw expected;
        }
        throw new AssertionError("expected refusal: " + message);
    }
}
