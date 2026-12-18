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

        try {
            load("jigsaw","{components:{food:{nutrition:1}}}");
            throw new AssertionError("guessed unported component map validation");
        } catch (UnsupportedOperationException expected) {
            assert expected.getMessage().contains("food component");
        }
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
