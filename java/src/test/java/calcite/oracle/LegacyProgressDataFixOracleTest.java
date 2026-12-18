package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class LegacyProgressDataFixOracleTest {
    public static void main(String[] args) {
        check("stats", """
                {"DataVersion":1451,"stat.playOneMinute":5,"stat.killEntity.PigZombie":2,
                "stat.mineBlock.minecraft.grass":7,"stat.useItem.minecraft.planks":9,
                "stat.craftItem.minecraft.spawn_egg":1,"unrelated":10}
                """, """
                {"stats":{"minecraft:custom":{"minecraft:play_time":5},"minecraft:killed":{"minecraft:zombified_piglin":2},"minecraft:mined":{"minecraft:grass_block":7},"minecraft:used":{"minecraft:oak_planks":9}}}
                """);
        check("stats", """
                {"DataVersion":1480,"stats":{"minecraft:mined":{"minecraft:melon_block":1,"grass_path":2},
                "minecraft:custom":{"swim_one_cm":5,"dive_one_cm":-6.5},"fixture:other":{"ice":7}}}
                """, """
                {"DataVersion":1480,"stats":{"fixture:other":{"ice":7},"minecraft:custom":{"minecraft:walk_on_water_one_cm":5,"minecraft:walk_under_water_one_cm":-6},"minecraft:mined":{"minecraft:dirt_path":2,"minecraft:melon":1}}}
                """);
        check("advancements", """
                {"DataVersion":1343,"minecraft:recipes/building_blocks/brick_block":{"done":true},
                "minecraft:recipes/misc/sugar":{"done":false},"minecraft:adventure/adventuring_time":{"criteria":{"nether":"n","extreme_hills":"h"}},
                "nether/use_lodestone":{"done":true}}
                """, """
                {"minecraft:adventure/adventuring_time":{"criteria":{"minecraft:nether_wastes":"n","minecraft:windswept_hills":"h"}},"minecraft:adventure/use_lodestone":{"done":true},"minecraft:recipes/building_blocks/bricks":{"done":true},"minecraft:recipes/misc/sugar_from_sugar_cane":{"done":false}}
                """);
        refuse("stats", "{\"stats\":{\"minecraft:used\":{\"chain\":1}}}");
        refuse("stats", "{\"stat.unknownThing\":2}");
        refuse("stats", "{\"DataVersion\":1342,\"stat.playOneMinute\":1}");
        refuse("stats", "{\"DataVersion\":2700,\"stats\":{\"minecraft:used\":{\"chain\":1}}}");
        refuse("advancements", """
                {"DataVersion":2500,"minecraft:nether/use_lodestone":{},"minecraft:adventure/use_lodestone":{}}
                """);
        System.out.println("Legacy progress datafix: numeric statistics, typed identifiers, recipe names and scope");
    }

    private static void check(String kind, String json, String expected) {
        var input = Map.<String, Object>of("type", kind, "json", json);
        var actual = ProgressDataFixOracle.run(input, List.of(), false, true);
        if (!Map.of("json", expected.strip()).equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
        try {
            ProgressDataFixOracle.run(input, List.of(), true, false);
            throw new AssertionError("legacy data migrated without its flag");
        } catch (UnsupportedOperationException allowed) { }
    }

    private static void refuse(String kind, String json) {
        try {
            ProgressDataFixOracle.run(Map.of("type", kind, "json", json), List.of(), false, true);
            throw new AssertionError("accepted unsupported legacy progress: " + json);
        } catch (UnsupportedOperationException allowed) { }
    }
}
