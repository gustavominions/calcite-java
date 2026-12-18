package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class LegacyTextFlatOptionsTest {
    public static void main(String[] args) {
        String old = "2;7,2x3:2,2,1:1,5:5,12:1;12;village(distance=12),stronghold";
        String named = "3;minecraft:bedrock,2*minecraft:dirt:2,minecraft:grass,stone:1,planks:5,sand:1;12;village(distance=12),stronghold";
        var translated = run(1343, old);
        require(translated.equals(run(1343, named)));
        require(translated.equals(run(1451, named)));
        String settings = savedWorldgen(translated);
        require(settings.contains("biome:\"minecraft:snowy_plains\""));
        require(settings.contains("{block:\"minecraft:air\",height:64},{block:\"minecraft:bedrock\",height:1},"
                + "{block:\"minecraft:podzol\",height:2},{block:\"minecraft:grass_block\",height:1},"
                + "{block:\"minecraft:granite\",height:1},{block:\"minecraft:dark_oak_planks\",height:1},"
                + "{block:\"minecraft:red_sand\",height:1}"));
        require(settings.contains("spacing:12,type:\"minecraft:random_spread\""));
        require(!settings.contains("minecraft:stronghold"));
        require(!((String)translated.get("level")).contains("generatorOptions"));
        require(savedWorldgen(run(1343, "")).contains("{block:\"minecraft:grass_block\",height:1}"));

        refuse(1342, old);
        refuse(1452, named);
        refuse(1343, "2;6;1");
        refuse(1343, "2;3:15;1");
        refuse(1343, "3;demo:stone;1");
        refuse(1343, "3;minecraft;1");
        refuse(1343, "3;minecraft:bedrock;44");
        refuse(1343, "3;minecraft:bedrock;1;monument");
        System.out.println("Legacy flat text: numeric and named parity, old block variants, biome, structure and bounds");
    }

    private static Map<String, Object> run(int version, String options) {
        String level = "{Data:{DataVersion:" + version + ",LevelName:\"flat\",generatorName:\"flat\",RandomSeed:3L,"
                + "generatorOptions:\"" + options + "\"}}";
        var files = List.of(Map.of("path", "level.dat", "snbt", level));
        return PostLayoutFileFixOracle.run(Map.of("files", files), List.of(), false, false, true);
    }

    private static String savedWorldgen(Map<String, Object> result) {
        for (Object item : (List<?>)result.get("tree"))
            if (item instanceof Map<?, ?> row && "world/data/minecraft/world_gen_settings.dat".equals(row.get("path")))
                return (String)row.get("snbt");
        throw new AssertionError("missing saved world generation file");
    }

    private static void refuse(int version, String options) {
        try {
            run(version, options);
            throw new AssertionError("accepted outside the legacy flat text scope");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("unexpected migrated flat world");
    }
}
