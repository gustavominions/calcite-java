package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.ScalarItemStacks;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Only the already supported ordinary player sheep shear, over authenticated stock loot documents. */
final class StockSheepShearingLoot {
    static final String PATH="shearing/sheep",SEQUENCE="minecraft:"+PATH;
    private StockSheepShearingLoot(){}

    // This checks the complete root and each child, not just the roll
    // count. The known native context has one positive root alternative
    // (color and unsheared), one positive item for each child roll, no
    // modifiers and exactly one uniform [1,3] draw from the root sequence.
    // Nested table random_sequence fields do not create their own context.
    static boolean matches(Map<String,Object> documents){
        var children=new ArrayList<Map<String,Object>>();
        for(var dye:ScalarItemStacks.DyeColor.values()){
            String color=dye.saved(),path=PATH+"/"+color;
            children.add(Map.of("type","minecraft:loot_table","value","minecraft:"+path,
                    "condition",Map.of("type","minecraft:entity_properties","entity","this","predicate",Map.of(
                            "minecraft:components",Map.of("minecraft:sheep/color",color),
                            "minecraft:type_specific/sheep",Map.of("sheared",false)))));
            var expected=Map.of("type","minecraft:shearing","random_sequence","minecraft:"+path,
                    "pools",List.of(Map.of("entries",List.of(Map.of("type","minecraft:item","name","minecraft:"+color+"_wool")),
                            "rolls",Map.of("type","minecraft:uniform","min",new NumberToken("1"),"max",new NumberToken("3")))));
            if(!expected.equals(documents.get(path)))return false;
        }
        var expected=Map.of("type","minecraft:shearing","random_sequence",SEQUENCE,"pools",List.of(Map.of(
                "rolls",new NumberToken("1"),"entries",List.of(Map.of("type","minecraft:alternatives","children",children)))));
        return expected.equals(documents.get(PATH));
    }
}
