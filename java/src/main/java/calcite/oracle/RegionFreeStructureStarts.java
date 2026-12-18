package calcite.oracle;

// Stock starts read and obsolete files dropped by pinned Calcite storage/filefix.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.Set;

/** Validates the positive projection only when the complete virtual tree has no regions. */
final class RegionFreeStructureStarts {
    private static final Set<String> NAMES = Set.of("Monument", "Stronghold", "Mineshaft", "Temple",
            "Mansion", "Fortress", "EndCity");

    private RegionFreeStructureStarts() {}

    static boolean contains(String path) {
        return path.startsWith("data/") && path.endsWith(".dat") && NAMES.contains(name(path));
    }

    static void check(String path, CompoundTag file) {
        if (!contains(path) || file.children().containsKey("DataVersion") && !(file.children().get("DataVersion") instanceof IntTag)
                || !(file.children().get("data") instanceof CompoundTag body)
                || !(body.children().get("Features") instanceof CompoundTag features)
                || features.children().size() > 256) throw outside();
        for (var raw : features.children().values()) {
            if (!(raw instanceof CompoundTag start)
                    || !(start.children().get("ChunkX") instanceof IntTag x) || Math.abs((long)x.value()) > 1_875_000
                    || !(start.children().get("ChunkZ") instanceof IntTag z) || Math.abs((long)z.value()) > 1_875_000) throw outside();
            var id = start.children().get("id");
            if (id != null && (!(id instanceof StringTag named) || !named.value().equals(name(path)))) throw outside();
        }
    }

    private static String name(String path) { return path.substring(5, path.length() - 4); }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the typed region-free legacy structure start slice");
    }
}
