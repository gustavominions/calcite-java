package calcite.oracle;

import calcite.world.GeneratedStructureLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class GeneratedStructureFileFixTest {
    private static final String TAG = "{DataVersion:4189,data:{memo:\"untouched\"}}";

    public static void main(String[] args) {
        var directories = Set.of("generated/demo/structures/empty", "generated/other/structure");
        var files = Set.of("generated/demo/structures/nested/house.nbt");
        var moves = GeneratedStructureLayout.renames(4772, directories, files);
        equal("generated/demo/structure", moves.get("generated/demo/structures"));
        equal("generated/demo/structure/empty", moves.get("generated/demo/structures/empty"));
        equal("generated/demo/structure/nested/house.nbt", moves.get("generated/demo/structures/nested/house.nbt"));
        equal(Map.of(), GeneratedStructureLayout.renames(4773, directories, files));

        var result = run(4772, List.copyOf(directories), List.of(
                Map.of("path", "generated/demo/structures/nested/house.nbt", "snbt", TAG),
                Map.of("path", "generated/other/structure/tower.nbt", "text", "untouched")));
        var tree = ((List<?>)result.get("tree")).stream().map(row -> (Map<?, ?>)row)
                .collect(Collectors.toMap(row -> row.get("path"), row -> row));
        equal(true, tree.get("world/generated/demo/structure/empty").get("dir"));
        equal(TAG, tree.get("world/generated/demo/structure/nested/house.nbt").get("snbt"));
        equal("untouched", tree.get("world/generated/other/structure/tower.nbt").get("text"));
        equal(false, tree.containsKey("world/generated/demo/structures"));

        refuse(4772, List.of("generated/demo/structures", "generated/demo/structure"), List.of());
        refuse(4772, List.of("generated/demo/structures"), List.of(
                Map.of("path", "generated/demo/structure/existing.nbt", "snbt", TAG)));
        refuse(4772, List.of("generated/demo/structures/house.nbt"), List.of(
                Map.of("path", "generated/demo/structures/house.nbt", "snbt", TAG)));
        refuse(4772, List.of("generated/demo/structures"), List.of(
                Map.of("path", "generated/demo/structures/region.mca", "chunks", List.of())));
        refuse(4773, List.copyOf(directories), List.of());
        System.out.println("Generated template rename: stored content, empty folders, target collisions and version boundary");
    }

    private static Map<String, Object> run(int version, List<String> dirs, List<Map<String, Object>> templates) {
        var files = new ArrayList<>(templates);
        files.addFirst(Map.of("path", "level.dat", "snbt", "{Data:{DataVersion:" + version + ",LevelName:\"test\"}}"));
        return PostLayoutFileFixOracle.run(Map.of("files", files, "dirs", dirs), List.of(), true, true, true);
    }

    private static void refuse(int version, List<String> dirs, List<Map<String, Object>> files) {
        try {
            run(version, dirs, files);
            throw new AssertionError("accepted outside the successful generated template rename");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
