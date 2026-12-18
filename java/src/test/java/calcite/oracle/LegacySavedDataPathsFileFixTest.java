package calcite.oracle;

import calcite.world.LegacyWorldSavedDataPaths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class LegacySavedDataPathsFileFixTest {
    private static final Map<String, Object> LEVEL = file("level.dat", "{Data:{DataVersion:4189,LevelName:\"path test\"}}");
    private static final String SAVED = "{DataVersion:3416,kept:{message:\"same\",number:7b}}";

    public static void main(String[] args) {
        var files = List.of(LEVEL, file("data/idcounts.dat", SAVED), file("data/map_007.dat", SAVED),
                file("data/map_7.dat", SAVED), file("data/command_storage_a.b-c_d.dat", SAVED),
                file("data/command_storage_Foo.dat", SAVED), file("data/scoreboard.dat", SAVED),
                file("data/stopwatches.dat", SAVED), file("data/random_sequences.dat", SAVED),
                Map.<String, Object>of("path", "data/map_1.dat.txt", "text", "not a map file\n"));
        var result = run(files);
        for (String path : List.of("data/minecraft/maps/last_id.dat", "data/minecraft/maps/007.dat",
                "data/minecraft/maps/7.dat", "data/a.b-c_d/command_storage.dat", "data/command_storage_Foo.dat",
                "data/minecraft/scoreboard.dat", "data/minecraft/stopwatches.dat", "data/minecraft/random_sequences.dat"))
            equal(SAVED, row(result, path).get("snbt"));
        for (String path : List.of("data/idcounts.dat", "data/map_007.dat", "data/map_7.dat",
                "data/command_storage_a.b-c_d.dat", "data/scoreboard.dat", "data/stopwatches.dat", "data/random_sequences.dat"))
            equal(null, row(result, path));
        equal("not a map file\n", row(result, "data/map_1.dat.txt").get("text"));
        equal(Optional.empty(), LegacyWorldSavedDataPaths.destination("data/command_storage_.dat"));
        equal(Optional.empty(), LegacyWorldSavedDataPaths.destination("data/map_-.dat"));
        equal(Optional.of("data/minecraft/maps/000321.dat"), LegacyWorldSavedDataPaths.destination("data/map_000321.dat"));

        for (String path : List.of("data/raids.dat", "data/villages.dat", "data/unknown.dat", "DIM1/data/map_0.dat",
                "data/minecraft/map_0.dat", "data/map_0.mca", "data/command_storage_..dat", "data/command_storage_...dat")) {
            var extra = new ArrayList<>(files);
            extra.add(file(path, SAVED));
            refuse(extra);
        }
        var duplicate = new ArrayList<>(files);
        duplicate.add(files.get(1));
        refuse(duplicate);
        refuse(List.of(LEVEL, file("data/map_x.dat", SAVED)));
        System.out.println("Legacy global saved data: exact virtual moves, unchanged payloads, unmatched names and scope");
    }

    private static Map<String, Object> run(List<Map<String, Object>> files) {
        return PostLayoutFileFixOracle.run(Map.of("files", files, "dirs", List.of("data/minecraft")),
                List.of(), false, false, true);
    }

    private static Map<?, ?> row(Map<String, Object> result, String path) {
        for (Object item : (List<?>)result.get("tree"))
            if (item instanceof Map<?, ?> file && ("world/" + path).equals(file.get("path"))) return file;
        return null;
    }

    private static Map<String, Object> file(String path, String snbt) {
        return Map.of("path", path, "snbt", snbt);
    }

    private static void refuse(List<Map<String, Object>> files) {
        try {
            run(files);
            throw new AssertionError("accepted outside the global saved data paths scope");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void equal(Object expected, Object got) {
        if (!Objects.equals(expected, got)) throw new AssertionError("expected " + expected + ", got " + got);
    }
}
