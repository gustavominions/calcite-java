package calcite.wire;

import calcite.game.MobEffects;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/** Pinned stock potion registry and its effect definitions. */
public final class StockPotionContents {
    private StockPotionContents() {}
    private record Definition(String name,int[] effects) {}
    private static final Definition[] DEFINITIONS={
        new Definition("minecraft:water",new int[]{}),
        new Definition("minecraft:mundane",new int[]{}),
        new Definition("minecraft:thick",new int[]{}),
        new Definition("minecraft:awkward",new int[]{}),
        new Definition("minecraft:night_vision",new int[]{15,3600,0}),
        new Definition("minecraft:long_night_vision",new int[]{15,9600,0}),
        new Definition("minecraft:invisibility",new int[]{13,3600,0}),
        new Definition("minecraft:long_invisibility",new int[]{13,9600,0}),
        new Definition("minecraft:leaping",new int[]{7,3600,0}),
        new Definition("minecraft:long_leaping",new int[]{7,9600,0}),
        new Definition("minecraft:strong_leaping",new int[]{7,1800,1}),
        new Definition("minecraft:fire_resistance",new int[]{11,3600,0}),
        new Definition("minecraft:long_fire_resistance",new int[]{11,9600,0}),
        new Definition("minecraft:swiftness",new int[]{0,3600,0}),
        new Definition("minecraft:long_swiftness",new int[]{0,9600,0}),
        new Definition("minecraft:strong_swiftness",new int[]{0,1800,1}),
        new Definition("minecraft:slowness",new int[]{1,1800,0}),
        new Definition("minecraft:long_slowness",new int[]{1,4800,0}),
        new Definition("minecraft:strong_slowness",new int[]{1,400,3}),
        new Definition("minecraft:turtle_master",new int[]{1,400,3,10,400,2}),
        new Definition("minecraft:long_turtle_master",new int[]{1,800,3,10,800,2}),
        new Definition("minecraft:strong_turtle_master",new int[]{1,400,5,10,400,3}),
        new Definition("minecraft:water_breathing",new int[]{12,3600,0}),
        new Definition("minecraft:long_water_breathing",new int[]{12,9600,0}),
        new Definition("minecraft:healing",new int[]{5,1,0}),
        new Definition("minecraft:strong_healing",new int[]{5,1,1}),
        new Definition("minecraft:harming",new int[]{6,1,0}),
        new Definition("minecraft:strong_harming",new int[]{6,1,1}),
        new Definition("minecraft:poison",new int[]{18,900,0}),
        new Definition("minecraft:long_poison",new int[]{18,1800,0}),
        new Definition("minecraft:strong_poison",new int[]{18,432,1}),
        new Definition("minecraft:regeneration",new int[]{9,900,0}),
        new Definition("minecraft:long_regeneration",new int[]{9,1800,0}),
        new Definition("minecraft:strong_regeneration",new int[]{9,450,1}),
        new Definition("minecraft:strength",new int[]{4,3600,0}),
        new Definition("minecraft:long_strength",new int[]{4,9600,0}),
        new Definition("minecraft:strong_strength",new int[]{4,1800,1}),
        new Definition("minecraft:weakness",new int[]{17,1800,0}),
        new Definition("minecraft:long_weakness",new int[]{17,4800,0}),
        new Definition("minecraft:luck",new int[]{25,6000,0}),
        new Definition("minecraft:slow_falling",new int[]{27,1800,0}),
        new Definition("minecraft:long_slow_falling",new int[]{27,4800,0}),
        new Definition("minecraft:wind_charged",new int[]{35,3600,0}),
        new Definition("minecraft:weaving",new int[]{36,3600,0}),
        new Definition("minecraft:oozing",new int[]{37,3600,0}),
        new Definition("minecraft:infested",new int[]{38,3600,0}),
        new Definition("minecraft:freezing",new int[]{40,900,0}),
        new Definition("minecraft:long_freezing",new int[]{40,1800,0}),
    };
    private static final Map<String,Integer> IDS=new HashMap<>();
    private static final List<List<ScalarItemStacks.PotionEffect>> BASE;
    static {
        var all=new ArrayList<List<ScalarItemStacks.PotionEffect>>(DEFINITIONS.length);
        for(int id=0;id<DEFINITIONS.length;id++){
            IDS.put(DEFINITIONS[id].name(),id);
            int[] effects=DEFINITIONS[id].effects();
            var base=new ArrayList<ScalarItemStacks.PotionEffect>(effects.length/3);
            for(int i=0;i<effects.length;i+=3)base.add(new ScalarItemStacks.PotionEffect(
                    MobEffects.REGISTRY.get(effects[i]),new MobEffects.Details(effects[i+1],effects[i+2])));
            all.add(List.copyOf(base));
        }
        BASE=List.copyOf(all);
    }
    public static int index(String name){return IDS.getOrDefault(name,-1);}
    public static String name(int id){return id>=0&&id<DEFINITIONS.length?DEFINITIONS[id].name():null;}
    /** The unscaled base effects are immutable stock registry facts. */
    public static List<ScalarItemStacks.PotionEffect> baseEffects(String name){
        if(name==null)return List.of();
        int id=index(name);
        if(id<0)throw new IllegalArgumentException("unknown stock potion");
        return BASE.get(id);
    }
    public static List<ScalarItemStacks.PotionEffect> effects(ScalarItemStacks.PotionValue potion){
        var base=baseEffects(potion.potion());
        if(potion.effects().isEmpty())return base;
        if(base.isEmpty())return potion.effects();
        var out=new ArrayList<ScalarItemStacks.PotionEffect>(base.size()+potion.effects().size());
        out.addAll(base);out.addAll(potion.effects());return List.copyOf(out);
    }
}
