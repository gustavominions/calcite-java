package calcite.world;

import java.util.List;
import java.util.Map;

public final class BlockEntitySaveOracleTest {
    public static void main(String[] args) {
        var jig=load("jigsaw","{name:\"namespace:ok\",pool:\"Example:x\",target:\"t\",selection_priority:-2.01d}");
        assert snbt(jig).contains("name:\"namespace:ok\"");
        assert snbt(jig).contains("pool:\"minecraft:empty\"") && snbt(jig).contains("selection_priority:-3");
        assert snbt(jig).contains("joint:\"aligned\"");
        assert jig.get("problems").equals(List.of("|Failed to decode value '\"Example:x\"' from field 'pool': "+
                "Not a valid resource location: Example:x Non [a-z0-9_.-] character in namespace of identifier: Example:x"));

        var gateway=load("end_gateway","{Age:-2.3125d,exit_portal:[L;30000000L,1L,0L],ExactTeleport:-0.25f}");
        assert snbt(gateway).contains("Age:-3L") && snbt(gateway).contains("ExactTeleport:1b")
                && !snbt(gateway).contains("exit_portal");
        assert gateway.get("problems").equals(List.of());

        var conduit=load("conduit","{Target:[-1.9d,2,3L,4b,5]}");
        assert snbt(conduit).equals("{Target:[I;-1,2,3,4]}");
        assert ((List<?>)conduit.get("problems")).getFirst().toString().endsWith("Input is not a list of 4 ints");

        var structure=load("structure_block","{posX:-47.25d,sizeY:2.7d,mode:\"CORNER\",seed:-5.25d}");
        assert snbt(structure).contains("posX:-48") && snbt(structure).contains("sizeY:2")
                && snbt(structure).contains("seed:-6L");
        assert structure.get("problems").equals(List.of());

        assert snbt(load("bell","{x:800,unretained:\"old\",z:-7}")).equals("{}");
        assert snbt(load("potent_sulfur","{countdown:9223372036854775807L}")).equals("{countdown:-1}");
        assert BlockEntitySaveOracle.run(Map.of("id","minecraft:comparator","snbt","{}")).equals(Map.of("snbt","{OutputSignal:0}"));

        // Native components_loaded diagnoses the full map but the block_entity
        // probe emits only saveWithoutMetadata. FoodProperties.DIRECT_CODEC
        // requires nutrition and saturation, with non-negative nutrition.
        // The old assertion predates this detached component codec.
        String plain="{final_state:\"minecraft:air\",joint:\"aligned\",name:\"minecraft:empty\","+
                "placement_priority:0,pool:\"minecraft:empty\",selection_priority:0,target:\"minecraft:empty\"}";
        assert load("jigsaw","{}").equals(Map.of("snbt",plain,"problems",List.of()));
        assert load("jigsaw","{components:{food:{nutrition:1}}}").equals(Map.of("snbt",plain,"problems",List.of(
                "|Failed to decode value '{food:{nutrition:1}}' from field 'components': "+
                "No key saturation in MapLike[{nutrition:1}] missed input: {food:{nutrition:1}}")));
        assert load("jigsaw","{components:{food:{nutrition:-1,saturation:0.5f}}}").equals(Map.of("snbt",plain,"problems",List.of(
                "|Failed to decode value '{food:{nutrition:-1,saturation:0.5f}}' from field 'components': "+
                "Value must be non-negative: -1 missed input: {food:{nutrition:-1,saturation:0.5f}}")));
        assert load("jigsaw","{components:{food:{nutrition:5,saturation:2.4f}}}").equals(
                Map.of("snbt",plain,"problems",List.of()));
        try {
            load("unsupported_type","{}");
            throw new AssertionError("guessed an unsupported type");
        } catch (UnsupportedOperationException expected) {
            assert expected.getMessage().contains("minecraft:unsupported_type");
        }
    }
    private static Map<String,Object> load(String kind,String data) {
        return BlockEntitySaveOracle.run(Map.of("id","minecraft:"+kind,"snbt",data,"problems",true));
    }
    private static String snbt(Map<String,Object> data) { return (String)data.get("snbt"); }
}
