package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class FlatWorldgenDataFixOracleTest {
    private static final String FLAT = "{marker:\"untouched\",dimensions:{overworld:{type:\"minecraft:overworld\","
            + "generator:{type:\"minecraft:flat\",settings:{biome:\"mountains\","
            + "layers:[{height:1,block:\"grass\"},{height:2,block:\"chain\"}],"
            + "structures:{structures:{\"minecraft:village\":{spacing:32}},stronghold:{distance:32}}}}}}}";
    private static final String TARGET = "{dimensions:{\"minecraft:overworld\":{generator:{settings:{biome:\"minecraft:%s\","
            + "layers:[{block:\"minecraft:short_grass\",height:1},{block:\"minecraft:iron_chain\",height:2}],"
            + "structures:{\"minecraft:stronghold\":{distance:32,type:\"minecraft:concentric_rings\"},"
            + "\"minecraft:village\":{spacing:32,type:\"minecraft:random_spread\"}}},"
            + "type:\"minecraft:flat\"},type:\"minecraft:overworld\"}},marker:\"untouched\"}";

    public static void main(String[] args) {
        check(FLAT, "2832", TARGET.formatted("windswept_hills"));
        check(FLAT, "2966", TARGET.formatted("mountains"));
        check(FLAT.replace("mountains", "deep_warm_ocean"), "2842", TARGET.formatted("warm_ocean"));
        check("{DataVersion:2966," + FLAT.substring(1), null,
                "{DataVersion:2966," + TARGET.formatted("mountains").substring(1));
        check(FLAT, "2967", TARGET.formatted("mountains").replace(
                "{\"minecraft:stronghold\":{distance:32,type:\"minecraft:concentric_rings\"},"
                        + "\"minecraft:village\":{spacing:32,type:\"minecraft:random_spread\"}}",
                "{stronghold:{distance:32},structures:{\"minecraft:village\":{spacing:32}}}"));
        for (String version : List.of("2831", "4541")) unsupported(FLAT, version);
        for (String outside : List.of(FLAT.replace("minecraft:flat", "minecraft:noise"),
                FLAT.replace("overworld:{", "custom:{"),
                FLAT.replace("overworld:{", "other:{},overworld:{"),
                FLAT.replace("block:\"grass\"", "block:42"),
                FLAT.replace("stronghold:{distance:32}", "stronghold:false"),
                FLAT.replace("stronghold:{distance:32}", "unknown:{distance:32}"))) unsupported(outside, "2832");
        System.out.println("Flat worldgen datafix: typed names, placement layouts, version boundaries and exclusions");
    }

    private static void check(String source, String version, String target) {
        var input = version == null ? Map.<String, Object>of("type", "world_gen_settings", "snbt", source)
                : Map.<String, Object>of("type", "world_gen_settings", "snbt", source, "version", version);
        var actual = FlatWorldgenDataFixOracle.run(input, List.of());
        if (!Map.of("snbt", target).equals(actual)) throw new AssertionError("expected " + target + ", got " + actual);
    }

    private static void unsupported(String source, String version) {
        try {
            FlatWorldgenDataFixOracle.run(Map.of("type", "world_gen_settings", "snbt", source, "version", version), List.of());
            throw new AssertionError("accepted unsupported flat worldgen: " + source + " at " + version);
        } catch (UnsupportedOperationException expected) { }
    }
}
