package calcite.oracle;

import calcite.wire.NbtCodec.LongTag;
import calcite.world.PostLayoutWorldFileFix;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class PostLayoutFileFixOracleTest {
    private static final String RULES = "data/minecraft/game_rules.dat";
    private static final String LEVEL = "{discard:77,Data:{DataVersion:4800,LastPlayed:5L,keep:\"same\","
            + "difficulty_settings:{hardcore:0.5d},singleplayer_uuid:[I;1,2,3,4]}}";

    public static void main(String[] args) {
        var rules = file(RULES, "{DataVersion:4800,data:{\"minecraft:spectators_generate_chunks\":0b,custom:3}}");
        var primary = file("level.dat", LEVEL);
        var backup = file("level.dat_old", "{Data:{DataVersion:4771,keep:\"backup\"}}");
        var fixture = Map.<String, Object>of("files", List.of(primary, backup, rules), "dirs", List.of("data/minecraft"));
        var result = PostLayoutFileFixOracle.run(fixture, List.of());
        String expectedLevel = "{DataVersion:5141,LastPlayed:0L,Version:{Id:5141,Name:\"26.4.1\",Series:\"main\",Snapshot:0b},"
                + "difficulty_settings:{hardcore:0.5d},keep:\"same\",singleplayer_uuid:[I;1,2,3,4]}";
        equal(expectedLevel, result.get("level"));
        equal(List.of(Map.of("path", "world", "dir", true), Map.of("path", "world/data", "dir", true),
                Map.of("path", "world/data/minecraft", "dir", true),
                Map.of("path", "world/" + RULES, "snbt", "{DataVersion:4899,data:{custom:3,\"minecraft:spectators_generate_chunks\":1b}}"),
                Map.of("path", "world/level.dat", "snbt", "{Data:" + expectedLevel + "}"),
                Map.of("path", "world/session.lock", "text", "☃")), result.get("tree"));
        equal(9, ((List<?>)result.get("lines")).size());
        equal(List.of(primary, backup, rules), fixture.get("files"));

        var absent = PostLayoutFileFixOracle.run(Map.of("files", List.of(primary)), List.of());
        equal("INFO Missing file: /" + RULES, ((List<?>)absent.get("lines")).get(1));
        equal(3, ((List<?>)absent.get("tree")).size());
        var parsed = SavedDataFixOracle.decode(Map.of("snbt", LEVEL), List.of());
        var plan = PostLayoutWorldFileFix.plan(parsed.root(), Optional.empty(), 123L);
        equal(new LongTag(123L), plan.level().children().get("LastPlayed"));
        equal(Optional.empty(), plan.gameRules());

        for (String version : List.of("4771", "4899", "5141"))
            refuse(Map.of("files", List.of(file("level.dat", LEVEL.replace("4800", version)))));
        refuse(Map.of("files", List.of(primary, Map.of("path", "region/r.0.0.mca", "chunks", List.of()))));
        refuse(Map.of("files", List.of(primary, file("filefix/upgrade_in_progress.json", "{}"))));
        refuse(Map.of("files", List.of(primary), "dirs", List.of("generated")));
        refuse(Map.of("files", List.of(primary, primary)));
        System.out.println("Post-layout filefix: typed metadata, rules, virtual cleanup, exact tree and version limits");
    }

    private static Map<String, Object> file(String path, String snbt) {
        return Map.of("path", path, "snbt", snbt);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static void refuse(Map<String, Object> input) {
        try {
            PostLayoutFileFixOracle.run(input, List.of());
            throw new AssertionError("accepted outside the post-layout filefix scope: " + input);
        } catch (UnsupportedOperationException expected) { }
    }
}
