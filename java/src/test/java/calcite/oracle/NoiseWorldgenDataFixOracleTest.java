package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class NoiseWorldgenDataFixOracleTest {
    private static final String ROOT = "{has_increased_height_already:1b,dimensions:{overworld:{type:\"minecraft:overworld\","
            + "generator:{type:\"minecraft:noise\",settings:%s,biome_source:%s}}}}";
    private static final String FIXED = "{type:\"minecraft:fixed\",biome:\"mountains\"}";

    public static void main(String[] args) {
        check(ROOT.formatted("\"minecraft:overworld\"", "{type:\"minecraft:vanilla_layered\",large_biomes:0.1f,seed:3L,x:7}"), "2831",
                "{dimensions:{\"minecraft:overworld\":{generator:{biome_source:{preset:\"minecraft:overworld\",type:\"minecraft:multi_noise\"},"
                        + "settings:\"minecraft:large_biomes\",type:\"minecraft:noise\"},type:\"minecraft:overworld\"}}}");
        check(ROOT.formatted("\"minecraft:overworld\"", FIXED), "2837",
                "{dimensions:{\"minecraft:overworld\":{generator:{biome_source:{biome:\"minecraft:windswept_hills\",type:\"minecraft:fixed\"},"
                        + "settings:\"minecraft:overworld\",type:\"minecraft:noise\"},type:\"minecraft:overworld\"}},has_increased_height_already:1b}");
        check(ROOT.formatted("{default_block:\"lightly_weathered_copper_block\",default_fluid:\"chain\","
                        + "structures:{stronghold:{distance:1},structures:{\"minecraft:village\":{spacing:32}}}}", FIXED), "2689",
                "{dimensions:{\"minecraft:overworld\":{generator:{biome_source:{biome:\"minecraft:windswept_hills\",type:\"minecraft:fixed\"},"
                        + "settings:{default_block:\"minecraft:exposed_copper\",default_fluid:\"minecraft:iron_chain\",structures:{"
                        + "\"minecraft:stronghold\":{distance:1,type:\"minecraft:concentric_rings\"},\"minecraft:village\":{spacing:32,type:\"minecraft:random_spread\"}}},"
                        + "type:\"minecraft:noise\"},type:\"minecraft:overworld\"}}}");
        check(ROOT.formatted("\"minecraft:overworld\"", "{type:\"minecraft:multi_noise\",preset:\"overworld_update_1_20\"}"), "3439",
                "{dimensions:{\"minecraft:overworld\":{generator:{biome_source:{preset:\"minecraft:overworld\",type:\"minecraft:multi_noise\"},"
                        + "settings:\"minecraft:overworld\",type:\"minecraft:noise\"},type:\"minecraft:overworld\"}},has_increased_height_already:1b}");

        String fixture = ROOT.formatted("\"minecraft:overworld\"", FIXED);
        refuse(fixture, "2557");
        refuse(fixture, "4541");
        refuse(fixture.replace("\"minecraft:noise\"", "\"minecraft:flat\""), "2831");
        refuse(fixture.replace("type:\"minecraft:overworld\"", "type:\"minecraft:custom\""), "2831");
        refuse(fixture.replace("overworld:{", "custom:{"), "2831");
        refuse(ROOT.formatted("\"minecraft:overworld\"", "{type:\"minecraft:multi_noise\",biomes:[{biome:\"minecraft:plains\"}]}"), "2831");
        refuse(fixture.replace("overworld:{", "\"minecraft:overworld\":{")
                .replace("\"mountains\"", "\"minecraft:plains\""), "2837");
        System.out.println("Noise worldgen datafix: layered and fixed sources, placements, preset boundaries and disjoint scope");
    }

    private static void check(String source, String version, String target) {
        var actual = NoiseWorldgenDataFixOracle.run(decode(source, version));
        if (!Map.of("snbt", target).equals(actual)) throw new AssertionError("expected " + target + ", got " + actual);
    }

    private static void refuse(String source, String version) {
        try {
            NoiseWorldgenDataFixOracle.run(decode(source, version));
            throw new AssertionError("accepted outside the typed noise settings slice: " + source + " at " + version);
        } catch (UnsupportedOperationException expected) { }
    }

    private static SavedDataFixOracle.Input decode(String snbt, String version) {
        return SavedDataFixOracle.decode(Map.of("type", "world_gen_settings", "snbt", snbt, "version", version), List.of());
    }
}
