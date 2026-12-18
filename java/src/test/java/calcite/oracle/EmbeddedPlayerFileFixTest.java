package calcite.oracle;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class EmbeddedPlayerFileFixTest {
    private static final String NIL = "world/players/data/00000000-0000-0000-0000-000000000000.dat";

    public static void main(String[] args) {
        var hardcore = run(4771, "{DataVersion:4189,UUID:[I;1,2,3,4],Health:19.0f}",
                ",difficulty_settings:{hardcore:1b},game_rules:{\"minecraft:spectators_generate_chunks\":0b}");
        var level = (String)hardcore.get("level");
        equal(true, level.contains("singleplayer_uuid:[I;1,2,3,4]"));
        equal(false, level.contains("Player:"));
        equal(null, saved(hardcore, NIL));
        equal("{DataVersion:4899,data:{\"minecraft:spectators_generate_chunks\":1b}}",
                saved(hardcore, "world/data/minecraft/game_rules.dat"));

        var oldest = run(4189, "{DataVersion:1343,UUIDMost:4294967298L,UUIDLeast:-4294967298L,Health:14.0f}", "");
        equal(true, ((String)oldest.get("level")).contains("singleplayer_uuid:[I;1,2,-2,-2]"));
        equal(null, saved(oldest, NIL));
        var noId = run(4771, "{DataVersion:4302,id:\"minecraft:player\",Health:11.5f,FallDistance:1.2f,XpLevel:3}", "");
        equal(true, ((String)noId.get("level")).contains("singleplayer_uuid:[I;0,0,0,0]"));
        equal("{DataVersion:4772,Health:11.5f,XpLevel:3,equipment:{},fall_distance:1.2000000476837158d,id:\"minecraft:player\"}",
                saved(noId, NIL));
        var current = run(4771, "{DataVersion:4312,Health:11.5f}", "");
        equal("{DataVersion:4772,Health:11.5f}", saved(current, NIL));

        for (String player : List.of("5", "{}", "{UUID:[I;1,2,3]}", "{UUID:\"bad\"}",
                "{DataVersion:2514,UUIDMost:7L,UUIDLeast:8L}", "{UUIDMost:0L,UUIDLeast:8L}",
                "{id:\"minecraft:pig\",Health:2.0f}", "{DataVersion:4773,Health:5.0f}",
                "{Health:4.0f,Inventory:[{id:\"minecraft:stone\",count:1}]}",
                "{Health:4.0f,equipment:{feet:{id:\"minecraft:stone\"}}}", "{RootVehicle:{Entity:{id:\"minecraft:pig\"}}}")) {
            try {
                run(4189, player, "");
                throw new AssertionError("accepted outside the typed embedded player scope: " + player);
            } catch (UnsupportedOperationException expected) { }
        }
        System.out.println("Embedded player: UUID-only, historical long pair, nil fallback, rule version and type bounds");
    }

    private static Map<String, Object> run(int version, String player, String other) {
        String level = "{Data:{DataVersion:" + version + ",LevelName:\"typed\",Player:" + player + other + "}}";
        return PostLayoutFileFixOracle.run(Map.of("files", List.of(Map.of("path", "level.dat", "snbt", level))),
                List.of(), false, true, true);
    }

    private static Object saved(Map<String, Object> result, String path) {
        for (Object entry : (List<?>)result.get("tree"))
            if (entry instanceof Map<?, ?> file && path.equals(file.get("path"))) return file.get("snbt");
        return null;
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
