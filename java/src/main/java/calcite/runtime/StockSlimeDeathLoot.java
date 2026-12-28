package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import java.util.*;

/** Full authenticated stock entities/slime table, plain player attacker. */
final class StockSlimeDeathLoot {
    static final String PATH="entities/slime",SEQUENCE="minecraft:"+PATH;
    private StockSlimeDeathLoot(){}
    static boolean matches(Map<String,Object> documents){
        var frog=Map.of("type","minecraft:damage_source_properties","predicate",Map.of("source_entity",Map.of("minecraft:entity_type","minecraft:frog")));
        var plain=Map.of("type","minecraft:item","condition",Map.of("type","minecraft:inverted","term",frog),
                "modifier",List.of(Map.of("type","minecraft:set_count","count",Map.of("type","minecraft:uniform",
                                "max",new NumberToken("2"),"min",new NumberToken("0"))),
                        Map.of("type","minecraft:enchanted_count_increase","count",Map.of("type","minecraft:uniform",
                                "max",new NumberToken("1.0"),"min",new NumberToken("0.0")),"enchantment","minecraft:looting")),
                "name","minecraft:slime_ball");
        var eaten=Map.of("type","minecraft:item","condition",frog,"modifier",
                Map.of("type","minecraft:set_count","count",new NumberToken("1")),"name","minecraft:slime_ball");
        var expected=Map.of("type","minecraft:entity","random_sequence",SEQUENCE,"pools",List.of(Map.of(
                "condition",Map.of("type","minecraft:entity_properties","entity","this","predicate",
                        Map.of("minecraft:type_specific/cube_mob",Map.of("size",new NumberToken("1")))),
                "entries",List.of(plain,eaten),"rolls",new NumberToken("1"))));
        return expected.equals(documents.get(PATH));
    }
}
