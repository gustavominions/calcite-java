package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class LegacyBuffetWorldgenTest {
    private static final String FIXED = """
            {"chunk_generator":{"type":"minecraft:caves"},
             "biome_source":{"type":"minecraft:fixed","options":{"biomes":["minecraft:hell","minecraft:plains"]}}}
            """.replace("\n", "").strip();
    private static final String FIXED_NBT = """
            {chunk_generator:{type:"minecraft:caves"},
             biome_source:{type:"minecraft:fixed",options:{biomes:["minecraft:hell","minecraft:plains"]}}}
            """;

    public static void main(String[] args) {
        String settings = datafix(FIXED_NBT);
        require(settings.contains("biome_source:{biome:\"minecraft:nether_wastes\",type:\"minecraft:fixed\"}"));
        require(settings.contains("settings:\"minecraft:caves\",type:\"minecraft:noise\"},type:\"minecraft:overworld_caves\""));
        require(saved(filefix(1343, "'" + FIXED + "'")).equals("{DataVersion:4772,data:" + settings + "}"));
        require(saved(filefix(1506, FIXED_NBT)).equals("{DataVersion:4772,data:" + settings + "}"));
        require(datafix("{chunk_generator:{type:\"minecraft:floating_islands\"},biome_source:{type:\"minecraft:fixed\",options:{biomes:[]}}}")
                .contains("biome_source:{biome:\"minecraft:ocean\",type:\"minecraft:fixed\"},seed:4L,settings:\"minecraft:floating_islands\""));
        require(datafix("{biome_source:{type:\"minecraft:vanilla_layered\"}}")
                .contains("biome_source:{preset:\"minecraft:overworld\",type:\"minecraft:multi_noise\"}"));
        require(settings.contains("seed:4L,type:\"minecraft:the_end\"") && settings.contains("seed:4L,type:\"minecraft:multi_noise\""));

        refuse(() -> datafix("{biome_source:{type:\"minecraft:fixed\",options:{biomes:[5]}}}"));
        refuse(() -> datafix("{biome_source:{type:\"minecraft:checkerboard\",options:{biomes:[\"minecraft:plains\"]}}}"));
        refuse(() -> datafix("{biome_source:{}}"));
        refuse(() -> datafix("{biome_source:{type:\"minecraft:fixed\",options:{biomes:[\"demo:custom\"]}}}"));
        refuse(() -> filefix(1343, "'{chunk_generator:{type:\"minecraft:caves\"}}'"));
        refuse(() -> filefix(1343, "'null'"));
        refuse(() -> filefix(1343, FIXED_NBT));
        refuse(() -> filefix(1506, "'" + FIXED + "'"));
        System.out.println("Legacy buffet: fixed cave/float, layered and defaults, stock biomes and strict option bounds");
    }

    private static String datafix(String options) {
        var input = Map.<String, Object>of("type", "world_gen_settings", "version", "2230",
                "snbt", "{generatorName:\"buffet\",RandomSeed:4L,generatorOptions:" + options + "}");
        return (String)LegacyWorldgenDataFixOracle.run(SavedDataFixOracle.decode(input, List.of())).get("snbt");
    }

    private static Map<String, Object> filefix(int version, String options) {
        var files = List.of(Map.of("path", "level.dat", "snbt", "{Data:{DataVersion:" + version
                + ",LevelName:\"buffet\",RandomSeed:4L,generatorName:\"buffet\",generatorOptions:" + options + "}}"));
        return PostLayoutFileFixOracle.run(Map.of("files", files), List.of(), false, false, true);
    }

    private static String saved(Map<String, Object> result) {
        for (Object item : (List<?>)result.get("tree"))
            if (item instanceof Map<?, ?> row && "world/data/minecraft/world_gen_settings.dat".equals(row.get("path")))
                return (String)row.get("snbt");
        throw new AssertionError("missing world generation settings");
    }

    private static void refuse(Runnable body) {
        try {
            body.run();
            throw new AssertionError("accepted outside the stock buffet slice");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("unexpected stock buffet settings");
    }
}
