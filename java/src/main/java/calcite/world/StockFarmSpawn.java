package calcite.world;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/** Spawn traits drawn by the five resident stock farm species, in finalizeSpawn order. */
public record StockFarmSpawn(String variant,String sound,int color,boolean baby,double followBonus,boolean leftHanded) {
    private static final Set<String> WARM=Set.copyOf(ClimateRouter.biomeTag("minecraft:spawns_warm_variant_farm_animals"));
    private static final Set<String> COLD=Set.copyOf(ClimateRouter.biomeTag("minecraft:spawns_cold_variant_farm_animals"));
    private static final Map<String,List<String>> SOUNDS=Map.of(
            "minecraft:cow",List.of("minecraft:classic","minecraft:moody"),
            "minecraft:pig",List.of("minecraft:big","minecraft:classic","minecraft:mini"),
            "minecraft:chicken",List.of("minecraft:classic","minecraft:picky"));
    private static final int[][] COLORS={{15,7,8,12,0},{7,8,0,15,12},{8,7,0,12,15}};
    /** Plain command finalizeSpawn shares these exact ordinary farm constructors. */
    public static final Set<String> PLAIN_SUMMON=Set.of("minecraft:cow","minecraft:pig","minecraft:sheep","minecraft:chicken","minecraft:mooshroom");
    public static StockFarmSpawn draw(String type,String biome,int groupSize,RandomGenerator random){
        boolean warm=WARM.contains(biome),cold=COLD.contains(biome);
        String variant=null,sound=null;int color=0;
        var sounds=SOUNDS.get(type);
        if(sounds!=null){
            // PriorityProvider returns tied matches in registry order, even a sole match consumes a draw.
            int pick=random.nextInt(warm&&cold?2:1);
            variant=cold&&pick==0?"minecraft:cold":warm?"minecraft:warm":"minecraft:temperate";
            sound=sounds.get(random.nextInt(sounds.size()));
        }else if(type.equals("minecraft:sheep")){
            var colors=COLORS[warm?1:cold?2:0];
            int pick=random.nextInt(100);
            color=pick<5?colors[0]:pick<10?colors[1]:pick<15?colors[2]:pick<18?colors[3]:
                    random.nextInt(500)<499?colors[4]:6;
        }else if(!type.equals("minecraft:mooshroom"))throw new IllegalArgumentException("not a resident farm animal: "+type);
        boolean baby=groupSize>0&&random.nextFloat()<=.05f;
        var mob=StockMobSpawn.draw(random);
        return new StockFarmSpawn(variant,sound,color,baby,mob.followBonus(),mob.leftHanded());
    }
}
