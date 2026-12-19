package calcite.oracle;

import calcite.wire.NbtCodec.StringTag;
import calcite.world.CommandSnbtPrefix;

import java.util.List;
import java.util.Map;

public final class StructurePaletteDataFixOracleTest {
    private static final String TEMPLATE = "{DataVersion:2502,size:[1,1,1],palette:[%s],blocks:[{pos:[0,0,0],state:0}],entities:[]}";

    public static void main(String[] args) {
        check(TEMPLATE.formatted("{Name:\"minecraft:cobblestone_wall\",Properties:{east:\"true\",west:\"false\",up:\"true\"}}"), "2502",
                "{id:\"minecraft:cobblestone_wall\",properties:{east:\"low\",up:\"true\",west:\"none\"}}");
        check(TEMPLATE.formatted("{Name:\"minecraft:cobblestone_wall\",Properties:{east:\"true\"}}"), "2503",
                "{id:\"minecraft:cobblestone_wall\",properties:{east:\"true\"}}");
        check(TEMPLATE.formatted("{Name:\"jigsaw\",Properties:{facing:\"up\"}},{Name:\"minecraft:redstone_wire\",Properties:{east:\"up\",west:\"none\",north:\"none\"}}"), "2517",
                "{id:\"jigsaw\",properties:{orientation:\"up_north\"}},{id:\"minecraft:redstone_wire\",properties:{east:\"up\",north:\"none\",west:\"side\"}}");
        check(TEMPLATE.formatted("{Name:\"minecraft:cauldron\",Properties:{level:\"2\"}},{Name:\"minecraft:cauldron\",Properties:{level:\"0\"}}"), "2678",
                "{id:\"minecraft:water_cauldron\",properties:{level:\"2\"}},{id:\"minecraft:cauldron\"}");
        check(TEMPLATE.formatted("{Name:\"semi_weathered_copper_block\"},{Name:\"mod:chain\"},{Name:\"minecraft:chain\"},{Name:2,Properties:{a:\"b\"}}"), "2689",
                "{id:\"minecraft:weathered_copper\"},{id:\"mod:chain\"},{id:\"minecraft:iron_chain\"},{id:2,properties:{a:\"b\"}}");
        check(TEMPLATE.formatted("{Name:\"minecraft:creaking_heart\",Properties:{active:\"true\"}},{Name:\"test_block\",Properties:{test_block_mode:1}}"), "4293",
                "{id:\"minecraft:creaking_heart\",properties:{creaking_heart_state:\"awake\"}},{id:\"test_block\",properties:{mode:\"\"}}");

        var palettes = TEMPLATE.formatted("").replace("palette:[]", "palette:[],palettes:[[{Name:\"grass\"}],[{Name:\"chain\"}]]");
        var result = run(palettes, "2730").get("snbt");
        if (!(result instanceof String text) || !text.contains("palettes:[[{id:\"minecraft:short_grass\"}],[{id:\"minecraft:iron_chain\"}]]"))
            throw new AssertionError("multiple palettes not upgraded: " + result);
        String fixture = TEMPLATE.formatted("{Name:\"minecraft:grass\"}");
        unsupported(fixture, "1518");
        unsupported(fixture, "5006");
        unsupported(fixture.replace("state:0", "state:1"), "2502");
        unsupported(fixture.replace("state:0", "state:0,nbt:{}"), "2502");
        unsupported(fixture.replace("entities:[]", "entities:[{}]"), "2502");
        unsupported(fixture.replace("Name:", "id:"), "2502");
        jigsaw("grass{from:\"old\"}", "2730", "minecraft:short_grass{from:\"old\"}");
        jigsaw("chain[axis=x]{custom:1}", "3692", "minecraft:iron_chain[axis=x]{custom:1}");
        jigsaw("chain[axis=x]", "4541", "chain[axis=x]");
        jigsaw("grass", "3692", "grass");
        jigsaw("mod:grass[broken", "2730", "mod:grass[broken");
        jigsaw("[x]minecraft:grass", "2730", "[x]minecraft:grass");
        jigsaw("minecraft:grass{custom:[1]", "2730", "minecraft:short_grass{custom:[1]");
        unsupported(jigsawSnbt("grass"), "2699");
        unsupported(jigsawSnbt("grass").replace("minecraft:jigsaw\",final_state", "minecraft:chest\",final_state"), "2730");
        unsupported(jigsawSnbt("grass").replace("final_state:\"grass\"", "final_state:1"), "2730");
        System.out.println("Structure palette datafix: versioned palette and jigsaw names, opaque suffixes and detached scope");
    }

    private static String jigsawSnbt(String state) {
        return TEMPLATE.formatted("{Name:\"minecraft:jigsaw\"}").replace("state:0",
                "state:0,nbt:{id:\"minecraft:jigsaw\",final_state:" + CommandSnbtPrefix.print(new StringTag(state))
                        + ",pool:\"mod:keep\"}");
    }

    private static void jigsaw(String source, String version, String expectedState) {
        String expected = "{DataVersion:2502,blocks:[{nbt:{final_state:"
                + CommandSnbtPrefix.print(new StringTag(expectedState))
                + ",id:\"minecraft:jigsaw\",pool:\"mod:keep\"},pos:[0,0,0],state:0}],entities:[],palette:[{id:\"minecraft:jigsaw\"}],size:[1,1,1]}";
        var actual = run(jigsawSnbt(source), version);
        if (!Map.of("snbt", expected).equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static void check(String source, String version, String entries) {
        String expected = "{DataVersion:2502,blocks:[{pos:[0,0,0],state:0}],entities:[],palette:[" + entries + "],size:[1,1,1]}";
        var actual = run(source, version);
        if (!Map.of("snbt", expected).equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static void unsupported(String source, String version) {
        try {
            run(source, version);
            throw new AssertionError("accepted an unsupported historical structure: " + source + " at " + version);
        } catch (UnsupportedOperationException expected) { }
    }

    private static Map<String, Object> run(String source, String version) {
        return StructurePaletteDataFixOracle.run(Map.of("type", "structure", "snbt", source, "version", version), List.of());
    }
}
