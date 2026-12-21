package calcite.world;

import java.util.Arrays;
import java.util.Random;

public final class BiomeSectionSamplingTest {
    public static void main(String[] args) {
        var random = new Random(4213L);
        for (int trial = 0; trial < 64; trial++) {
            int x0 = trial == 0 ? -29_999_968 : random.nextInt(-1800, 1800) * 16;
            int y0 = random.nextInt(-120, 120) * 16;
            int z0 = trial == 0 ? 29_999_968 : random.nextInt(-1800, 1800) * 16;
            var zoom = BiomeZoom.forObfuscatedSeed(random.nextLong());
            int initial = trial == 1 ? 17 : trial % 8;
            int constant = trial == 1 ? 2 : initial;
            int mode = trial % 4;
            BiomeZoom.QuartSource source = (x, y, z) -> switch (mode) {
                case 0, 1 -> constant;
                case 2 -> Math.floorMod(x + z * 13 + y * 5, 61);
                default -> Math.floorMod((x >> 1) + (z >> 1) * 9 + Math.clamp(y, (y0 >> 2), (y0 >> 2) + 3), 17);
            };
            var before = new RuntimePalette(RuntimePalette.Kind.BIOMES, 64, initial);
            var after = new RuntimePalette(RuntimePalette.Kind.BIOMES, 64, initial);
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                before.set(x, y, z, zoom.biome(source, x0 + x, y0 + y, z0 + z));
            zoom.fillSection(source, x0, y0, z0, after);
            if (!Arrays.equals(before.wire(), after.wire()))
                throw new AssertionError("wire palette changed at trial " + trial);
            if (!Arrays.equals(before.pack().palette(), after.pack().palette())
                    || !Arrays.equals(before.pack().data(), after.pack().data()))
                throw new AssertionError("saved palette changed at trial " + trial);
        }
        System.out.println("Biome section sampling: 64 exact wire and disk palettes");
    }
}
