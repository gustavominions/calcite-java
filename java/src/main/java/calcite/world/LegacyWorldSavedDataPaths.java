package calcite.world;

// Global saved-data paths of pinned Calcite storage/filefix.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** The 4772 relocation targets for files directly under the old global data directory. */
public final class LegacyWorldSavedDataPaths {
    private static final Pattern DATA_FILE = Pattern.compile("data/[a-zA-Z0-9_.-]{1,96}");
    private static final Pattern COMMAND = Pattern.compile("data/command_storage_([a-z0-9_.-]+)\\.dat");
    private static final Pattern MAP = Pattern.compile("data/map_([0-9]+)\\.dat");
    private static final Map<String, String> FIXED = Map.of(
            "data/idcounts.dat", "data/minecraft/maps/last_id.dat",
            "data/random_sequences.dat", "data/minecraft/random_sequences.dat",
            "data/scoreboard.dat", "data/minecraft/scoreboard.dat",
            "data/stopwatches.dat", "data/minecraft/stopwatches.dat");

    private LegacyWorldSavedDataPaths() {}

    /** Plans only the path. The caller supplies a regular file from the pre-4772 layout. */
    public static Optional<String> destination(String source) {
        if (!DATA_FILE.matcher(source).matches() || source.equals("data/.") || source.equals("data/.."))
            throw outside();
        var fixed = FIXED.get(source);
        if (fixed != null) return Optional.of(fixed);
        var map = MAP.matcher(source);
        if (map.matches()) return Optional.of("data/minecraft/maps/" + map.group(1) + ".dat");
        var storage = COMMAND.matcher(source);
        if (storage.matches()) {
            String namespace = storage.group(1);
            if (namespace.equals(".") || namespace.equals("..")) throw outside();
            return Optional.of("data/" + namespace + "/command_storage.dat");
        }
        return Optional.empty();
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the flat legacy global data paths slice");
    }
}
