package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;

public final class StockPoiUpdatesTest {
    public static void main(String[] args) throws Exception {
        var chunk = new ChunkPos(-31, 64);
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var old = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        var next = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.size(), 0);
        var points = new ArrayList<PoiChunkData.Record>();
        int[] types = {13, 14, 18};
        int[] states = Arrays.stream(types).map(type -> state(type, registry.size())).toArray();
        for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++) for (int x = 0; x < 8; x++) {
            boolean kept = x == 7 && y == 3 && z == 0;
            if ((3 * x + y + 2 * z) % 3 == 0) {
                int kind = (x + y + z) % 3;
                old.set(x, y, z, states[kind]);
                points.add(new PoiChunkData.Record(-496 + x, y, 1024 + z, StockPoiStates.name(types[kind]),
                        kept ? 0 : StockPoiStates.tickets(types[kind])));
                if (kept) next.set(x, y, z, states[kind]);
            }
            if (x == 0 && (y == 0 && z == 0 || y == 3 && z == 3)) next.set(x, y, z, states[1]);
        }
        var before = ChunkNbtDocument.createFull(chunk, 0).withSection(ChunkSectionNbt.create(0)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, old));
        var after = before.withSection(ChunkSectionNbt.create(0)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES, registry, next));
        var directory = Files.createTempDirectory("calcite-stock-poi-edit");
        try {
            if (!new GeneratedPoiAnvil(directory).initializeIfAbsent(chunk, 0, 1, points, 1, () -> {}))
                throw new AssertionError("initial POI save missing");
            var plan = StockPoiUpdates.prepare(directory, before, after, 0, 1).orElseThrow();
            // Actual pinned Calx faf2c24c PoiChunk.read, PoiSection.remove/add and PoiChunk.write.
            exact(plan.before(), "6b3748d54fa07591894d261864369b8febc6b42b1aca706d31c5ffb653ae9c24");
            exact(plan.after(), "9afd4a6ea210f07547e9e58c9c714d73cc05c6ceba415f68df4fe4a1c9ee6fe9");
            plan.write(3);
            try {
                plan.write(4);
                throw new AssertionError("stale plan could overwrite the newer slot");
            } catch (IOException expected) {
                if (!expected.getMessage().equals("POI section changed after preparation")) throw expected;
            }
            try (var file = AnvilRegionFile.openReadOnly(directory, -1, 2)) {
                if (file.timestamp(chunk) != 3 || !Arrays.equals(file.read(chunk).orElseThrow(), plan.after()))
                    throw new AssertionError("committed POI slot changed");
            }
            System.out.println("Stock POI edits: native section table reload/removal/replacement, exact NBT and stale save refusal");
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static int state(int type, int count) {
        for (int state = 0; state < count; state++) if (StockPoiStates.type(state) == type) return state;
        throw new AssertionError("missing stock POI state " + type);
    }

    private static void exact(byte[] bytes, String expected) throws Exception {
        var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!hash.equals(expected)) throw new AssertionError(hash + " != " + expected);
    }
}
