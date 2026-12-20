package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

public final class GeneratedPoiAnvilTest {
    public static void main(String[] args) throws Exception {
        var chunk = new ChunkPos(-31, 64);
        var points = new ArrayList<PoiChunkData.Record>();
        var names = List.of("home", "meeting", "lodestone");
        for (int section = -1; section < 2; section++) {
            for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++) for (int x = 0; x < 8; x++) {
                if ((3 * x + y + 2 * z) % (section == -1 ? 11 : 3) != 0) continue;
                int type = (x + y + z) % 3;
                points.add(new PoiChunkData.Record(-496 + x, section * 16 + y, 1024 + z,
                        "minecraft:" + names.get(type), type == 0 ? 1 : type == 1 ? 32 : 0));
            }
        }
        var temp = Files.createTempDirectory("calcite-generated-poi");
        try {
            var caller = new GeneratedPoiAnvil(temp);
            int[] publishes = {0};
            Runnable write = () -> publishes[0]++;
            expect(caller.initializeIfAbsent(chunk, -1, 3, points, 1717171717, write));
            expect(!caller.initializeIfAbsent(chunk, -1, 3, points, 55, write));
            var duplicate = new ArrayList<>(points);
            duplicate.add(points.getFirst());
            try {
                caller.initializeIfAbsent(chunk, -1, 3, duplicate, 56, write);
                throw new AssertionError("duplicate generated position should fail before publication");
            } catch (IOException expected) {
                expect(expected.getMessage().equals("duplicate generated POI position"));
            }
            expect(publishes[0] == 1);
            byte[] raw;
            try (var region = AnvilRegionFile.openReadOnly(temp, -1, 2)) {
                expect(region.timestamp(chunk) == 1717171717);
                raw = region.read(chunk).orElseThrow();
            }
            byte[] file = Files.readAllBytes(temp.resolve("r.-1.2.mca"));
            // Pinned Calx faf2c24c: three section tables from x/y/z scan, then RegionStorage.write.
            expect(digest(raw).equals("ddf176f02eac0cb03219e2e96b2d6682373ebf43f1da11509f085f2fbf57876d"));
            int header = AnvilRegionFile.HEADER_BYTES;
            expect(digest(Arrays.copyOf(file, header)).equals("04e7d98941d13d1ee0070cf98e3ad394769ff6f9d5ca77856f143a09f7a40abf"));
            expect(file.length == header + AnvilRegionFile.SECTOR_BYTES && file[header + 4] == AnvilCompression.DEFLATE.id());
            System.out.println("Generated POI: 107 native-ordered records, exact NBT and region header");
        } finally {
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static String digest(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("generated POI publication differs");
    }
}
