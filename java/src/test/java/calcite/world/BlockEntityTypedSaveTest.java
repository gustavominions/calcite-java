package calcite.world;

import java.util.List;
import java.util.Map;

public final class BlockEntityTypedSaveTest {
    public static void main(String[] args) {
        var hive=load("beehive","{bees:[{entity_data:{id:bee,Health:9.0f},ticks_in_hive:4.9d,min_ticks_in_hive:7b},{entity_data:{id:\"qa:unknown\"},ticks_in_hive:2,min_ticks_in_hive:3}],flower_pos:[-1.4d,2,3.5f]}");
        assert text(hive).contains("Health:9.0f,id:\"minecraft:bee\"");
        assert text(hive).contains("ticks_in_hive:4") && text(hive).contains("flower_pos:[I;-1,2,3]");
        assert ((List<?>)hive.get("problems")).getFirst().toString().contains("minecraft:entity_type]: qa:unknown");

        var piston=load("piston","{blockState:{id:oak_log,properties:{axis:x}},facing:-9.3d,progress:0.125f,source:256.0d}");
        assert text(piston).contains("id:\"minecraft:oak_log\",properties:{axis:\"x\"}");
        assert text(piston).contains("facing:3b") && text(piston).contains("source:1b");

        var beacon=load("beacon","{primary_effect:poison,secondary_effect:regeneration,Levels:19,CustomName:{text:q,color:blue}}");
        assert text(beacon).contains("Levels:0")&&!text(beacon).contains("primary_effect") && text(beacon).contains("minecraft:regeneration");

        try {
            load("beacon","{lock:{predicates:{food:{nutrition:1}}}}");
            throw new AssertionError("guessed unsupported lock codec");
        } catch(UnsupportedOperationException expected) {
            assert expected.getMessage().contains("lock predicate");
        }
    }
    private static Map<String,Object> load(String id,String data) {
        return BlockEntitySaveOracle.run(Map.of("id","minecraft:"+id,"snbt",data,"problems",true));
    }
    private static String text(Map<String,Object> reply) { return reply.get("snbt").toString(); }
}
