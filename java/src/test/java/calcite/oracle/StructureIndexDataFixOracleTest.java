package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Named;
import calcite.world.CommandSnbtPrefix;
import calcite.world.SavedStructureIndexMigration;

import java.util.List;
import java.util.Map;

public final class StructureIndexDataFixOracleTest {
    public static void main(String[] args) throws Exception {
        check(1487, """
                A:{id:"Temple",Children:[{id:"Iglu"}]},B:{id:"Temple",Children:[{id:"Iglu"},{id:"Other"}]},C:{id:"old",Children:[]}
                """, """
                A:{id:"Igloo"},B:{id:"Temple",Children:[{id:"Other"}]},C:{id:"Igloo"}
                """);
        check(1488, """
                A:{id:"Igloo",Children:[{id:"Iglu",Template:"minecraft:igloo/igloo_top"}]},
                B:{id:"Mansion",Children:[{id:"WMP",Template:"indoors_wall"},{id:"Other",Template:"indoors_wall"}]},
                C:{id:"Ocean_Ruin",Children:[{id:"ORP",Template:"minecraft:ruin/big_ruin8_mossy"},{id:"ORP",Template:3}]},
                D:{id:"Other",Children:5}
                """, """
                A:{id:"Igloo",Children:[{id:"Iglu",Template:"minecraft:igloo/top"}]},
                B:{id:"Mansion",Children:[{id:"WMP",Template:"indoors_wall_1"},{id:"Other",Template:"indoors_wall"}]},
                C:{id:"Ocean_Ruin",Children:[{id:"ORP",Template:"minecraft:underwater_ruin/big_mossy_8"},{id:"ORP",Template:""}]},
                D:{id:"Other",Children:[]}
                """);
        check(1919, """
                A:{id:":new_village",references:-2},B:{id:"New_Village",references:2.75d},C:{id:"custom:new_village",references:"zero"},D:7
                """, """
                A:{id:"minecraft:village",references:1},B:{id:"New_Village",references:2},C:{id:"custom:new_village",references:1},D:7
                """);
        check(2700, """
                A:{Children:[
                  {id:"minecraft:pcp",pool_element:{element_type:"minecraft:feature_pool_element",feature:{type:"minecraft:random_patch",
                    config:{state_provider:{type:"minecraft:weighted_state_provider",entries:[{data:{Name:"minecraft:fern"}}]}}}}},
                  {id:"minecraft:nvi",pool_element:{element_type:"minecraft:feature_pool_element",feature:{name:"minecraft:normal_tree",
                    config:{foliage_placer:{type:"minecraft:blob_foliage_placer"},leaves_provider:{state:{Name:"minecraft:oak_leaves"}}}}}},
                  {id:"minecraft:other",pool_element:{element_type:"minecraft:feature_pool_element",feature:{name:"minecraft:flower"}}},
                  {id:"minecraft:runtime",pool_element:{element_type:"minecraft:feature_pool_element",feature:{type:"minecraft:unknown",name:"minecraft:flower"}}}]}
                """, """
                A:{Children:[
                  {id:"minecraft:pcp",pool_element:{element_type:"minecraft:feature_pool_element",feature:"minecraft:patch_taiga_grass"}},
                  {id:"minecraft:nvi",pool_element:{element_type:"minecraft:feature_pool_element",feature:"minecraft:oak"}},
                  {id:"minecraft:other",pool_element:{element_type:"minecraft:feature_pool_element",feature:{name:"minecraft:flower"}}},
                  {id:"minecraft:runtime",pool_element:{element_type:"minecraft:feature_pool_element",feature:{type:"minecraft:unknown",name:"minecraft:flower"}}}]}
                """);

        String veryOld = wrap("A:{id:\"Temple\",Children:[{id:\"Iglu\"}],references:0}");
        var parsed = SavedDataFixOracle.decode(request(veryOld, -1), List.of());
        var original = NbtCodec.writeNamed(new Named("", parsed.root()));
        var root = (CompoundTag) NbtCodec.readNamed(original, NbtCodec.DEFAULT_LIMITS).tag();
        var fixed = SavedStructureIndexMigration.upgrade(root, parsed.version(), 1488);
        same(wrap("A:{id:\"Igloo\",references:0}"), CommandSnbtPrefix.print(fixed));
        same(veryOld, CommandSnbtPrefix.print(root));
        if (!fixed.equals(NbtCodec.readNamed(NbtCodec.writeNamed(new Named("", fixed)), NbtCodec.DEFAULT_LIMITS).tag()))
            throw new AssertionError("fixed structure index did not round-trip");
        refuse(1488, "A:{id:\"Temple\",Children:[{id:\"Iglu\"}]}");
        refuse(2211, "A:{id:\"minecraft:village\",references:0}");
        refuse(2701, "A:{Children:[{id:\"minecraft:jigsaw\",pool_element:{element_type:\"minecraft:feature_pool_element\",feature:{type:\"minecraft:flower\"}}}]}");
        refuse(2700, "A:{Children:[I;1,2,3]}");
        System.out.println("Structure index datafix: igloos, templates, villages, references and jigsaw features");
    }

    private static Map<String, Object> request(String snbt, int version) {
        return Map.of("type", "saved_data_structure_feature_indices", "snbt", snbt, "version", Integer.toString(version));
    }

    private static String wrap(String features) {
        return "{DataVersion:9999,data:{Features:{" + features + "},extra:42},rootExtra:\"keep\"}";
    }

    private static void check(int version, String old, String expected) {
        var fixed = SavedDataFixOracle.run(request(wrap(old), version), List.of());
        same(wrap(expected), (String) fixed.get("snbt"));
    }

    private static void same(String expected, String actual) {
        var root = SavedDataFixOracle.decode(request(expected, 0), List.of()).root();
        if (!CommandSnbtPrefix.print(root).equals(actual)) throw new AssertionError(actual);
    }

    private static void refuse(int version, String features) {
        try {
            SavedDataFixOracle.run(request(wrap(features), version), List.of());
            throw new AssertionError("unchanged index accepted: " + features);
        } catch (UnsupportedOperationException expected) { }
    }
}
