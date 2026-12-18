package calcite.oracle;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class RegionFreeStructureStartsTest {
    private static final Map<String, Object> LEVEL = file("level.dat",
            "{Data:{DataVersion:1343,LevelName:\"old\",generatorName:\"default\",generatorOptions:\"\",RandomSeed:7L}}");
    private static final Map<String, Object> TEMPLE = file("data/Temple.dat", """
            {DataVersion:1343,data:{Features:{"[3,4]":{ChunkX:3,ChunkZ:4,id:"Temple",Children:[{id:"TeDP"}]},
            "[4,5]":{ChunkX:4,ChunkZ:5,Children:[{id:"Iglu"}]}}}}
            """);

    public static void main(String[] args) {
        var paths = new ArrayList<String>();
        var files = new ArrayList<Map<String, Object>>();
        files.add(LEVEL);
        files.add(TEMPLE);
        paths.add("data/Temple.dat");
        for (String id : List.of("Monument", "Stronghold", "Mineshaft", "Mansion", "Fortress", "EndCity")) {
            String path = "data/" + id + ".dat";
            files.add(file(path, "{data:{Features:{old:{ChunkX:2,ChunkZ:-7,id:\"" + id + "\"}}}}"));
            paths.add(path);
        }
        files.add(file("data/map_007.dat", "{DataVersion:1343,data:{}}"));
        var outcome = run(files, List.of());
        var tree = ((List<?>)outcome.get("tree")).stream().map(row -> (Map<?, ?>)row).toList();
        for (String path : paths)
            require(tree.stream().noneMatch(row -> ("world/" + path).equals(row.get("path"))));
        require(tree.stream().anyMatch(row -> "world/data/minecraft/maps/007.dat".equals(row.get("path"))));
        require(tree.stream().anyMatch(row -> "world/data/minecraft/world_gen_settings.dat".equals(row.get("path"))));
        require(((List<?>)outcome.get("lines")).stream().noneMatch(line -> ((String)line).startsWith("ERROR")));

        refuse(List.of(LEVEL, TEMPLE), List.of("region"));
        refuse(List.of(LEVEL, TEMPLE, Map.of("path", "region/r.0.0.mca", "chunks", List.of())), List.of());
        refuse(List.of(LEVEL, TEMPLE, Map.of("path", "DIM-1/region/r.0.0.mca", "text", "opaque")), List.of());
        refuse(List.of(LEVEL, file("data/Temple.dat", "{data:{Features:{old:{ChunkX:\"x\",ChunkZ:0,id:\"Temple\"}}}}")), List.of());
        refuse(List.of(LEVEL, file("data/Temple.dat", "{data:{Features:{old:{ChunkX:1,ChunkZ:0,id:\"custom\"}}}}")), List.of());
        refuse(List.of(LEVEL, file("data/Temple_index.dat", "{data:{Features:{}}}")), List.of());
        System.out.println("Region-free legacy starts: obsolete stock files omitted only from the metadata tree");
    }

    private static Map<String, Object> run(List<Map<String, Object>> files, List<String> dirs) {
        return PostLayoutFileFixOracle.run(Map.of("files", files, "dirs", dirs), List.of(), false, false, true);
    }

    private static Map<String, Object> file(String path, String snbt) {
        return Map.of("path", path, "snbt", snbt);
    }

    private static void refuse(List<Map<String, Object>> files, List<String> dirs) {
        try {
            run(files, dirs);
            throw new AssertionError("accepted outside a complete region-free metadata tree");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void require(boolean expected) {
        if (!expected) throw new AssertionError("unexpected region-free structure result");
    }
}
