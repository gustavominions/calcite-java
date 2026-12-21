import calcite.world.PackedPalette;
import java.util.Arrays;
import java.util.Random;

/** Times section packing, not world generation or network output. Hash actual public results outside timing. */
public final class TerrainDiskPaletteBench {
    static volatile PackedPalette[] sink;
    public static void main(String[] args) {
        String profile = args[0];
        int size = profile.equals("biome") ? 64 : 4096;
        int[][] sections = new int[16][size];
        var random = new Random(7849);
        for (int s = 0; s < sections.length; s++) for (int i = 0; i < size; i++) {
            sections[s][i] = switch (profile) {
                case "uniform" -> 10_000 + s;
                case "layers" -> 512 + ((i / 256 + s) % 11) * 139;
                case "mixed" -> (i & 15) == 0 ? 50_000 + random.nextInt(23) : (i / 256 + s) % 13;
                case "diverse" -> random.nextInt(1024) * 6143;
                case "biome" -> random.nextInt(6) * 127;
                default -> throw new IllegalArgumentException(profile);
            };
        }
        int reps = size == 64 ? 4096 : 256;
        long checksum = 1;
        for (int r = 0; r < 24; r++) {
            var out = new PackedPalette[reps];
            long t = System.nanoTime();
            for (int i = 0; i < reps; i++) {
                int[] input = sections[i & 15];
                out[i] = size == 64 ? PackedPalette.biomes(input) : PackedPalette.blocks(input);
            }
            long ns = System.nanoTime() - t;
            sink = out;
            for (int s = 0; s < sections.length; s++) {
                checksum = 31 * checksum + Arrays.hashCode(out[s].palette());
                checksum = 31 * checksum + Arrays.hashCode(out[s].words());
            }
            if (r >= 12) System.out.println(ns / (reps * 1000.0));
        }
        System.out.println("checksum " + checksum);
    }
}
