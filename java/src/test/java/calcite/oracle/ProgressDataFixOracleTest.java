package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class ProgressDataFixOracleTest {
    public static void main(String[] args) {
        check("stats", """
                {"DataVersion":2709,"stats":{"minecraft:mined":{"grass":1,"minecraft:short_grass":3},
                "minecraft:custom":{"play_one_minute":4,"big":3000000000},"minecraft:used":{"pottery_shard_skull":2.7,"chain":-1.2},
                "minecraft:killed":{"zombie":"unknown","cow":3},"custom:untouched":{"raw":2.0}}}
                """, null, """
                {"DataVersion":2709,"stats":{"custom:untouched":{"raw":2.0},"minecraft:custom":{"minecraft:big":-1294967296,"minecraft:play_time":4},"minecraft:killed":{"cow":3,"zombie":"unknown"},"minecraft:mined":{"minecraft:short_grass":3},"minecraft:used":{"minecraft:iron_chain":-1,"minecraft:skull_pottery_sherd":2}}}
                """);
        check("stats", """
                {"DataVersion":2700,"stats":{"minecraft:mined":{"chain":3},"minecraft:used":{"ocean_explorer_map":1}}}
                """, "4294971837", """
                {"DataVersion":2700,"stats":{"minecraft:mined":{"minecraft:chain":3},"minecraft:used":{"minecraft:ocean_monument_map":1}}}
                """);
        check("advancements", """
                {"DataVersion":2700,"nether/use_lodestone":{"done":true},
                "minecraft:husbandry/complete_catalogue":{"criteria":{"textures/entity/cat/british_shorthair.png":"b","textures/entity/cat/tabby.png":"c"}},
                "minecraft:adventure/adventuring_time":{"criteria":{"mountains":"old","minecraft:windswept_hills":"new","deep_warm_ocean":"o"}},
                "minecraft:adventure/kill_all_mobs":{"criteria":{"zombie":"t","pig":4}}}
                """, null, """
                {"minecraft:adventure/adventuring_time":{"criteria":{"minecraft:warm_ocean":"o","minecraft:windswept_hills":"new"}},"minecraft:adventure/kill_all_mobs":{"criteria":{"pig":4,"zombie":"t"}},"minecraft:adventure/use_lodestone":{"done":true},"minecraft:husbandry/complete_catalogue":{"criteria":{"minecraft:british_shorthair":"b","minecraft:tabby":"c"}}}
                """);
        refuse("stats", "{\"DataVersion\":2699,\"stats\":{\"minecraft:mined\":{\"grass\":1}}}");
        refuse("stats", "{DataVersion:2700,stats:{}}");
        refuse("stats", "{\"DataVersion\":3000,\"stats\":{\"minecraft:mined\":{\"minecraft:stone\":1}}}");
        refuse("advancements", "{\"DataVersion\":3000,\"foo:bar\":{\"done\":true}}");
        refuse("advancements", """
                {"DataVersion":4310,"minecraft:nether/use_lodestone":{},"minecraft:adventure/use_lodestone":{}}
                """);
        refuse("advancements", """
                {"DataVersion":3085,"minecraft:husbandry/complete_catalogue":{"criteria":{"textures/entity/cat/british_shorthair.png":"a","minecraft:british":"b"}}}
                """);
        System.out.println("Progress datafix: typed JSON counters and criteria, historical keys and version boundaries");
    }

    private static void check(String kind, String json, String version, String expected) {
        var input = version == null ? Map.<String, Object>of("type", kind, "json", json)
                : Map.<String, Object>of("type", kind, "json", json, "version", version);
        var actual = ProgressDataFixOracle.run(input, List.of());
        if (!Map.of("json", expected.strip()).equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static void refuse(String kind, String json) {
        try {
            ProgressDataFixOracle.run(Map.of("type", kind, "json", json), List.of());
            throw new AssertionError("accepted unsupported progress: " + json);
        } catch (UnsupportedOperationException expected) { }
    }
}
