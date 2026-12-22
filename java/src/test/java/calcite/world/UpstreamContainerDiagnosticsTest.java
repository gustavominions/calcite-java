package calcite.world;

import java.util.List;
import java.util.Map;

public final class UpstreamContainerDiagnosticsTest {
    public static void main(String[] args) {
        check("minecraft:furnace", "{RecipesUsed:{\"minecraft:bread\":2,\"bread\":3}}",
                "Failed to decode value '{bread:3,\"minecraft:bread\":2}' from field 'RecipesUsed': Duplicate entry for key: 'ResourceKey[minecraft:recipe / minecraft:bread]' missed input: {\"minecraft:bread\":2}");
        check("minecraft:furnace", "{RecipesUsed:{foo:3,\"minecraft:foo\":4}}",
                "Failed to decode value '{foo:3,\"minecraft:foo\":4}' from field 'RecipesUsed': Duplicate entry for key: 'ResourceKey[minecraft:recipe / minecraft:foo]' missed input: {foo:3}");
        check("minecraft:furnace", "{RecipesUsed:{\"minecraft:bread\":2,\"bread\":3,\"BAD\":1,\"a:b\":\"x\"}}",
                "Failed to decode value '{BAD:1,\"a:b\":\"x\",bread:3,\"minecraft:bread\":2}' from field 'RecipesUsed': Not a number; Not a valid resource location: BAD Non [a-z0-9/._-] character in path of location: minecraft:BAD; Duplicate entry for key: 'ResourceKey[minecraft:recipe / minecraft:bread]' missed input: {BAD:1,\"a:b\":\"x\",\"minecraft:bread\":2}");
        check("minecraft:trial_spawner", "{normal_config:{spawn_range:500}}",
                "Failed to decode from map: Value 500 outside of range [1:128]");
        check("minecraft:trial_spawner", "{normal_config:{total_mobs:\"x\"}}",
                "Failed to decode from map: Not a number");
        check("minecraft:trial_spawner", "{normal_config:{total_mobs:-1.0f}}",
                "Failed to decode from map: Value -1.0 outside of range [0.0:3.4028235E38]");
        check("minecraft:trial_spawner", "{normal_config:{total_mobs:1.0e39d}}",
                "Failed to decode from map: Value Infinity outside of range [0.0:3.4028235E38]");
        check("minecraft:trial_spawner", "{normal_config:{ticks_between_spawn:-1}}",
                "Failed to decode from map: Value -1 outside of range [0:2147483647]");
        check("minecraft:trial_spawner", "{normal_config:{spawn_range:500,total_mobs:3.0f,ticks_between_spawn:\"soon\"}}",
                "Failed to decode from map: Not a number; Value 500 outside of range [1:128]");
        check("minecraft:trial_spawner", "{target_cooldown_length:-1,required_player_range:200}",
                "Failed to decode from map: Value 200 outside of range [1:128]; Value must be non-negative: -1");
        check("minecraft:trial_spawner", "{normal_config:{spawn_range:500},target_cooldown_length:-1,required_player_range:200}",
                "Failed to decode from map: Value 200 outside of range [1:128]; Value must be non-negative: -1; Value 500 outside of range [1:128]");
        check("minecraft:trial_spawner", "{normal_config:{spawn_range:500},ominous_config:{total_mobs:-1.0f}}",
                "Failed to decode from map: Value -1.0 outside of range [0.0:3.4028235E38]; Value 500 outside of range [1:128]");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:[{data:{entity:{id:\"minecraft:zombie\"}},weight:-1},{data:{entity:{id:\"minecraft:husk\"}},weight:1}]}}",
                "Failed to decode from map: Value must be non-negative: -1");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:[{data:5,weight:1}]}}",
                "Failed to decode from map: Not a map: 5");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:[{data:{entity:{},equipment:5},weight:1}]}}",
                "Failed to decode from map: Not a map: 5");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:[{data:{entity:{},custom_spawn_rules:{block_light_limit:20}},weight:1}]}}",
                "Failed to decode from map: Light values must be withing range [0, 15]");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:[{data:{entity:{},equipment:{loot_table:\"rig:gear\",slot_drop_chances:\"x\"}},weight:1}]}}",
                "Failed to decode from map: Failed to parse either. First: Not a number; Second: Not a map: \"x\"");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:[{data:{entity:{},equipment:{loot_table:\"rig:gear\",slot_drop_chances:{head:\"x\",nohand:0.5f}}},weight:1}]}}",
                "Failed to decode from map: Unknown element name: nohand; Not a number missed input: {head:\"x\",nohand:0.5f}");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:[{data:{entity:{},equipment:5},weight:-1},{data:5,weight:1}]}}",
                "Failed to decode from map: Not a map: 5; Value must be non-negative: -1; Not a map: 5");
        check("minecraft:trial_spawner", "{normal_config:{spawn_potentials:5}}",
                "Failed to decode from map: Not a list: 5");
        check("minecraft:trial_spawner", "{normal_config:{loot_tables_to_eject:[{data:\"Not An ID\",weight:1},{data:\"rig:loot\",weight:4}]}}",
                "Failed to decode from map: Not a valid resource location: Not An ID Non [a-z0-9/._-] character in path of location: minecraft:Not An ID");
        check("minecraft:trial_spawner", "{normal_config:{loot_tables_to_eject:[{data:\"Not An ID\",weight:-1},{data:\"rig:loot\",weight:4}]}}",
                "Failed to decode from map: Value must be non-negative: -1; Not a valid resource location: Not An ID Non [a-z0-9/._-] character in path of location: minecraft:Not An ID");
        check("minecraft:trial_spawner", "{normal_config:{loot_tables_to_eject:5}}",
                "Failed to decode from map: Not a list: 5");
        check("minecraft:trial_spawner", "{normal_config:{items_to_drop_when_ominous:\"Not An ID\"}}",
                "Failed to decode from map: Not a valid resource location: Not An ID Non [a-z0-9/._-] character in path of location: minecraft:Not An ID");
        check("minecraft:trial_spawner", "{normal_config:{items_to_drop_when_ominous:5}}",
                "Failed to decode from map: Not a string");
        check("minecraft:trial_spawner", "{registered_players:5,current_mobs:5,cooldown_ends_at:\"x\",next_mob_spawns_at:\"x\",total_mobs_spawned:-1,spawn_data:5,ejecting_loot_table:5}",
                "");
        check("minecraft:trial_spawner", "{spawn_data:{entity:{},equipment:\"nope\"},ejecting_loot_table:\"Bad Id\"}",
                "");
        check("minecraft:barrel", "{Items:[{Slot:0b,id:\"minecraft:apple\",count:1,components:{\"minecraft:max_stack_size\":16,\"max_stack_size\":32}}]}",
                "Failed to decode value '{Slot:0b,components:{max_stack_size:32,\"minecraft:max_stack_size\":16},count:1,id:\"minecraft:apple\"}' from field 'Items' at index 0': Duplicate entry for key: 'PatchKey[type=minecraft:max_stack_size, removed=false]' missed input: {max_stack_size:32}");
        check("minecraft:barrel", "{Items:[{Slot:0b,id:\"minecraft:apple\",count:1,components:{\"!minecraft:max_stack_size\":{},\"!max_stack_size\":{}}}]}",
                "Failed to decode value '{Slot:0b,components:{\"!max_stack_size\":{},\"!minecraft:max_stack_size\":{}},count:1,id:\"minecraft:apple\"}' from field 'Items' at index 0': Duplicate entry for key: 'PatchKey[type=minecraft:max_stack_size, removed=true]' missed input: {\"!minecraft:max_stack_size\":{}}");
        var partial = BlockEntitySaveOracle.run(Map.of("id", "minecraft:trial_spawner",
                "snbt", "{normal_config:{total_mobs:1.0e39d,spawn_range:5}}", "problems", true));
        if (!"{normal_config:{spawn_range:5}}".equals(partial.get("snbt"))) throw new AssertionError(partial);
    }
    private static void check(String type, String data, String message) {
        var result = BlockEntitySaveOracle.run(Map.of("id", type, "snbt", data, "problems", true));
        var expected = message.isEmpty() ? List.of() : List.of("|" + message);
        if (!expected.equals(result.get("problems"))) throw new AssertionError(data + "\nexpected " + expected + "\ngot " + result.get("problems"));
    }
}
