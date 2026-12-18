package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class LegacyFlatWorldgenTest {
    public static void main(String[] args) {
        String options = """
                {layers:[{block:"minecraft:bedrock",height:1},{block:"minecraft:grass_block",height:2}],
                 biome:"minecraft:ice_flats",structures:{village:{distance:"12"},stronghold:{}}}
                """;
        var result = run(1519, options);
        String settings = worldgen(result);
        require(settings.contains("biome:\"minecraft:snowy_plains\""));
        require(settings.contains("layers:[{block:\"minecraft:air\",height:64},{block:\"minecraft:bedrock\",height:1},"
                + "{block:\"minecraft:grass_block\",height:2}]"));
        require(settings.contains("\"minecraft:village\":{salt:10387312,separation:8,spacing:12,type:\"minecraft:random_spread\"}"));
        require(!settings.contains("minecraft:stronghold"));
        require(settings.contains("generate_features:0b,seed:3L"));
        require(settings.contains("seed:3L,type:\"minecraft:the_end\"") && settings.contains("seed:3L,type:\"minecraft:multi_noise\""));
        require(!((String)result.get("level")).contains("generatorOptions"));

        String withRings = worldgen(run(1519,
                "{structures:{village:{distance:\"-1\"},stronghold:{count:\"4\",distance:\"0\",spread:\"3\"}}}"));
        require(withRings.contains("spacing:9,type:\"minecraft:random_spread\""));
        require(withRings.contains("{count:4,distance:1,spread:3,type:\"minecraft:concentric_rings\"}"));
        String defaults = worldgen(run(1519, null));
        require(defaults.contains("spacing:32,type:\"minecraft:random_spread\""));
        require(defaults.contains("{count:128,distance:32,spread:3,type:\"minecraft:concentric_rings\"}"));
        require(!worldgen(run(1519, "{}")).contains("minecraft:stronghold"));

        refuse(1518, options);
        refuse(1519, "\"3;minecraft:bedrock;1;village\"");
        refuse(1519, "{biome:\"demo:custom\"}");
        refuse(1519, "{layers:[{block:\"demo:custom\",height:1}]}");
        refuse(1519, "{structures:{oceanmonument:{spacing:\"32\"}}}");
        refuse(1519, "{structures:{village:{distance:12}}}");
        System.out.println("Typed legacy flat world: air layer, biome rename, placements, preserved seeds and scope");
    }

    private static Map<String, Object> run(int version, String options) {
        String level = "{Data:{DataVersion:" + version + ",LevelName:\"flat\",generatorName:\"flat\",RandomSeed:3L,MapFeatures:0b"
                + (options == null ? "" : ",generatorOptions:" + options) + "}}";
        var files = List.of(Map.of("path", "level.dat", "snbt", level));
        return PostLayoutFileFixOracle.run(Map.of("files", files), List.of(), false, false, true);
    }

    private static String worldgen(Map<String, Object> result) {
        for (Object item : (List<?>)result.get("tree"))
            if (item instanceof Map<?, ?> row && "world/data/minecraft/world_gen_settings.dat".equals(row.get("path")))
                return (String)row.get("snbt");
        throw new AssertionError("missing saved world generation file");
    }

    private static void refuse(int version, String options) {
        try {
            run(version, options);
            throw new AssertionError("accepted outside the typed legacy flat world scope");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void require(boolean correct) {
        if (!correct) throw new AssertionError("unexpected typed flat world result");
    }
}
