package calcite.oracle;

import calcite.world.CommandSnbtPrefix;
import calcite.world.PoiChunkData;
import calcite.wire.NbtCodec.CompoundTag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class PoiChunkDataFixTest {
    public static void main(String[] args) {
        // Independent outputs from calcite faf2c24c, including the version-only controls.
        check(null,
                "{Sections:{1:{Valid:1b}},note:9,\"-1\":{x:1},\"0\":[{type:bee_hive,z:\"a\"},{type:unemployed},{type:\"minecraft:nitwit\"},{type:3},4],\"15\":7,\"16\":[1]}",
                "{\"-1\":{x:1},\"16\":[1],DataVersion:5141,Sections:{\"0\":{Records:[{type:\"minecraft:beehive\",z:\"a\"},{type:\"unemployed\"}]},\"15\":{Records:7}},note:9}", false);
        check("2208",
                "{Sections:{label:{Valid:1b,Records:[{type:\":bee_hive\",data:1},{type:\"x:bee_hive\"},{type:\"Bee_hive\"},{type:\"minecraft:unemployed\"},2]}}}",
                "{DataVersion:5141,Sections:{label:{Records:[{data:1,type:\"minecraft:beehive\"},{type:\"x:bee_hive\"},{type:\"Bee_hive\"}]}}}", false);
        check("2209",
                "{Sections:{label:{Valid:1b,Records:[{type:bee_hive}]},bad:2},s:4}",
                "{DataVersion:5141,Sections:{bad:2,label:{Records:[{type:\"bee_hive\"}]}},s:4}", false);
        check("2218",
                "{Sections:{a:{Valid:1b,Records:[{type:\"minecraft:nitwit\"},{type:nitwit},{type:\":nitwit\"},{other:4},7]},b:{Records:[I;2,3]}}}",
                "{DataVersion:5141,Sections:{a:{Records:[{type:\"nitwit\"},{type:\":nitwit\"}],Valid:1b},b:{Records:[I;2,3]}}}", false);
        check("3096",
                "{Sections:{a:{Records:[{type:\"minecraft:unemployed\"},{}]},b:{Valid:0b,Records:\"bad\"}}}",
                "{DataVersion:5141,Sections:{a:{Records:[]},b:{Records:\"bad\",Valid:0b}}}", false);
        check("-300000000",
                "{\"0\":[{type:bee_hive},{type:\"minecraft:nitwit\"}]}",
                "{DataVersion:5141,Sections:{\"0\":{Records:[{type:\"bee_hive\"},{type:\"minecraft:nitwit\"}]}}}", false);
        check("3097",
                "{Sections:{a:{Records:[{type:\"minecraft:unemployed\"}]}}}",
                "{DataVersion:5141,Sections:{a:{Records:[{type:\"minecraft:unemployed\"}]}}}", true);
        check("7000",
                "{DataVersion:7000,Sections:{a:{Records:[]}}}",
                "{DataVersion:7000,Sections:{a:{Records:[]}}}", true);
        check(null,
                "{DataVersion:\"not numeric\",\"0\":[{type:\"minecraft:home\"}]}",
                "{DataVersion:5141,Sections:{\"0\":{Records:[{type:\"minecraft:home\"}]}}}", false);
    }

    private static void check(String version, String source, String expected, boolean stampOnly) {
        var parsed = (CompoundTag) CommandSnbtPrefix.read(source, 0).orElseThrow().value();
        String before = CommandSnbtPrefix.print(parsed);
        int from = version == null ? PoiChunkData.storedVersion(parsed) : Integer.parseInt(version);
        var fixed = PoiChunkData.upgrade(parsed, from);
        if (!expected.equals(CommandSnbtPrefix.print(fixed)) || !before.equals(CommandSnbtPrefix.print(parsed)))
            throw new AssertionError("POI root migration from " + from);
        var input = new HashMap<String, Object>(Map.of("type", "poi_chunk", "snbt", source));
        if (version != null) input.put("version", version);
        try {
            var result = SavedDataFixOracle.run(input, List.of());
            if (stampOnly || !Map.of("snbt", expected).equals(result)) throw new AssertionError("POI output: " + result);
        } catch (UnsupportedOperationException unsupported) {
            if (!stampOnly) throw unsupported;
        }
    }
}
