package calcite.world;

import java.util.List;
import java.util.Map;

public final class BlockEntityContainerSaveTest {
    public static void main(String[] args) {
        var slots=load("hopper","{TransferCooldown:-0.25f,Items:[{Slot:255,id:stone},{Slot:257,id:sand,count:4.95d},{Slot:1,id:dirt,count:2},{Slot:3,id:apple,components:{\"!food\":{}}}]}");
        assert snbt(slots).equals("{Items:[{Slot:1b,count:2,id:\"minecraft:dirt\"},{Slot:3b,components:{\"!minecraft:food\":{}},count:1,id:\"minecraft:apple\"}],TransferCooldown:-1}");
        assert problems(slots).isEmpty();

        var crafted=load("crafter","{Items:[{Slot:1b,id:torch}],disabled_slots:[I;8,6,2,1,6,-1],triggered:-7}");
        assert snbt(crafted).contains("disabled_slots:[I;2,6,8]") && snbt(crafted).contains("triggered:-7");
        assert problems(crafted).isEmpty();

        var lock=load("barrel","{Items:[{id:air}],lock:{items:[dirt,stick],count:{min:2,max:7}},LootTable:\"qa:some/loot\",LootTableSeed:-3.125d}");
        assert snbt(lock).equals("{LootTable:\"qa:some/loot\",LootTableSeed:-4L,lock:{count:{max:7,min:2},items:[\"minecraft:dirt\",\"minecraft:stick\"]}}");
        assert problems(lock).isEmpty(); // The item list was not read after the loot table was retained.

        var pot=load("decorated_pot","{sherds:{back:{id:brick,count:1,components:{rarity:common,max_stack_size:64}}},item:{id:air}}");
        assert snbt(pot).equals("{sherds:{back:{components:{\"minecraft:max_stack_size\":64,\"minecraft:rarity\":\"common\"},id:\"minecraft:brick\"}}}");
        assert problems(pot).getFirst().toString().endsWith("Item must not be minecraft:air");

        var stove=load("smoker","{cooking_total_time:-2.25d,RecipesUsed:{\"b:bad\":5L,dirt:3.95f,\"minecraft:dirt\":9}}");
        assert snbt(stove).contains("RecipesUsed:{\"b:bad\":5,\"minecraft:dirt\":3}") && snbt(stove).contains("cooking_total_time:-3");
        assert problems(stove).getFirst().toString().contains("Duplicate entry for key: 'ResourceKey[minecraft:recipe / minecraft:dirt]'");

        var errors=load("hopper","{LootTable:\"B:wrong!\",Items:[{Slot:\"x\",id:air,count:0,components:5}],components:{max_stack_size:0}}");
        assert problems(errors).size()==3;
        assert problems(errors).getFirst().toString().contains("from field 'LootTable'");
        assert problems(errors).get(1).toString().endsWith("Not a map: 5; Value must be within range [1;99]: 0; Item must not be minecraft:air; Not a number");
        assert problems(errors).getLast().toString().contains("from field 'components'");

        try {
            BlockEntitySaveOracle.run(Map.of("id","minecraft:chest","snbt","{Items:[{id:apple,components:{food:{nutrition:2,saturation:1.0f}}}]}"));
            throw new AssertionError("guessed an unsupported saved food component");
        } catch(UnsupportedOperationException expected) {
            assert expected.getMessage().contains("food component");
        }
    }
    private static Map<String,Object> load(String id,String data) {
        return BlockEntitySaveOracle.run(Map.of("id","minecraft:"+id,"snbt",data,"problems",true));
    }
    private static String snbt(Map<String,Object> output) { return output.get("snbt").toString(); }
    private static List<?> problems(Map<String,Object> output) { return (List<?>)output.get("problems"); }
}
