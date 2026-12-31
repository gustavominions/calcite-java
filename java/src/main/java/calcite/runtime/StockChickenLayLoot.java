package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Complete authored stock GIFT table, one selected positive alternative.
 * No weighted choice, modifier, count provider or sequence draw. */
final class StockChickenLayLoot {
    static final String PATH="gameplay/chicken_lay",SEQUENCE="minecraft:"+PATH;
    private static final List<String> VARIANTS=List.of("minecraft:temperate","minecraft:warm","minecraft:cold");
    private StockChickenLayLoot(){}
    static String item(String variant){
        return switch(variant){
            case "minecraft:temperate" -> "minecraft:egg";
            case "minecraft:warm" -> "minecraft:brown_egg";
            case "minecraft:cold" -> "minecraft:blue_egg";
            default -> null;
        };
    }
    static boolean verified(Map<String,Object> documents){
        var children=new ArrayList<Map<String,Object>>();
        for(String variant:VARIANTS)children.add(Map.of("type","minecraft:item","name",item(variant),
                "condition",Map.of("type","minecraft:entity_properties","entity","this",
                        "predicate",Map.of("minecraft:components",Map.of("minecraft:chicken/variant",variant)))));
        return Map.of("type","minecraft:gift","random_sequence",SEQUENCE,
                "pools",List.of(Map.of("rolls",new NumberToken("1"),"entries",
                        List.of(Map.of("type","minecraft:alternatives","children",children))))).equals(documents.get(PATH));
    }
}
