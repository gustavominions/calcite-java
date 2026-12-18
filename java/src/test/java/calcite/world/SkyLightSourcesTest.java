package calcite.world;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Random;

public final class SkyLightSourcesTest {
    private static final String EXPECTED = "c21ef2dbd4364b4063ce25939f6b99382d5b8f40a1e87fa66721bf2875f82af7";
    private final MessageDigest digest = MessageDigest.getInstance("SHA-256");
    private final ByteBuffer intBytes = ByteBuffer.allocate(4);
    private int edits, fills, thresholds;

    private SkyLightSourcesTest() throws Exception {}

    public static void main(String[] args) throws Exception {
        new SkyLightSourcesTest().run();
    }

    private void run() throws Exception {
        var worlds = new HashMap<Long, Fixture>();
        try (var resource = getClass().getResourceAsStream("light-sources-edits-26.4.1.tsv");
             var source = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            int minY = 0, sections = 0;
            for (String line; (line = source.readLine()) != null;) {
                String[] fields = line.split("\t");
                int[] a = Arrays.stream(fields).skip(1).mapToInt(Integer::parseInt).toArray();
                switch (fields[0]) {
                    case "case" -> { minY = a[0]; sections = a[1]; worlds.clear(); }
                    case "chunk" -> worlds.put(key(a[0], a[1]), new Fixture(minY, sections));
                    case "fill" -> fillGeometry(worlds, a);
                    case "set" -> worlds.get(key(a[0] >> 4, a[2] >> 4)).put(a[0], a[1], a[2], a[3], true);
                    case "sources" -> worlds.get(key(a[0], a[1])).fill();
                    default -> throw new AssertionError("unrecognized source fixture");
                }
            }
        }
        var random = new Random(0x260401);
        for (int bottom : new int[]{-64, 0, 16}) {
            var fixture = new Fixture(bottom, 4);
            for (int edit = 0; edit < 8000; edit++) {
                if (edit % 79 == 0) fixture.fill();
                int state = switch (edit % 6) {
                    case 0, 1 -> 0;
                    case 2 -> 1;
                    case 3 -> 89;
                    case 4 -> 4926;
                    default -> random.nextInt(37840);
                };
                fixture.put(random.nextInt(16), bottom + random.nextInt(64), random.nextInt(16), state, true);
            }
        }
        String hash = HexFormat.of().formatHex(digest.digest());
        if (!EXPECTED.equals(hash) || edits != 24043 || fills != 315 || thresholds != 129041)
            throw new AssertionError("official 26.4.1 sky-source comparison differs: " + hash);
        System.out.println("SkyLightSourcesTest: 24,043 edits, 315 fills, 129,041 vanilla thresholds");
    }

    private void fillGeometry(Map<Long, Fixture> worlds, int[] a) {
        for (int y = a[1]; y <= a[4]; y++)
            for (int x = a[0]; x <= a[3]; x++)
                for (int z = a[2]; z <= a[5]; z++)
                    worlds.get(key(x >> 4, z >> 4)).put(x, y, z, a[6], false);
    }

    private final class Fixture {
        final WorldChunk chunk;
        final SkyLightSources light;
        Fixture(int minY, int sections) {
            chunk = new WorldChunk(minY, sections, ChunkProperties.vanilla26_4_1());
            light = new SkyLightSources(chunk, LightStates.vanilla26_4_1());
        }
        void put(int x, int y, int z, int state, boolean incremental) {
            x &= 15; z &= 15;
            chunk.setBlock(x, y, z, state);
            if (incremental) {
                light.update(x, y, z);
                edits++;
                value(light.lowestSourceY(x, z));
                value(light.highestLowestSourceY());
            }
        }
        void fill() {
            light.fillFrom();
            fills++;
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    value(light.lowestSourceY(x, z));
            value(light.highestLowestSourceY());
        }
    }

    private void value(int expected) {
        intBytes.clear();
        intBytes.putInt(expected);
        digest.update(intBytes.array());
        thresholds++;
    }
    private static long key(int x, int z) { return (x & 0xffffffffL) | ((long) z << 32); }
}
