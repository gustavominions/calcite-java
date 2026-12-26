package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Stock VegetationBlock.updateShape on single, dry cells with tag-only support. */
final class LiveVegetationSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> NORMAL=types("coarse_dirt","dirt","farmland","grass_block","moss_block","mud",
                "muddy_mangrove_roots","mycelium","pale_moss_block","podzol","rooted_dirt");
    private static final Map<Integer,Set<Integer>> SUPPORTS=groups();

    private LiveVegetationSupport(){}
    private static Set<Integer> types(String... names){
        var ids=new HashSet<Integer>();
        for(var name:names){
            int id=R.blockTypeId("minecraft:"+name);
            if(id<0)throw new IllegalStateException("missing stock vegetation tag entry "+name);
            ids.add(id);
        }
        return Set.copyOf(ids);
    }
    private static Set<Integer> extend(Set<Integer> base,String... more){
        var set=new HashSet<>(base);set.addAll(types(more));return Set.copyOf(set);
    }
    private static void group(Map<Integer,Set<Integer>> groups,Set<Integer> support,String... plants){
        for(int plant:types(plants))if(groups.put(plant,support)!=null)throw new IllegalStateException("duplicate vegetation group");
    }
    private static Map<Integer,Set<Integer>> groups(){
        // Exact recursively expanded 26.4.1 stock block tag contents. The
        // native shape/survival/placement class tables restrict the owners below.
        var normal=NORMAL;
        var dry=extend(normal,"sand","red_sand","suspicious_sand","terracotta",
                "white_terracotta","orange_terracotta","magenta_terracotta","light_blue_terracotta",
                "yellow_terracotta","lime_terracotta","pink_terracotta","gray_terracotta","light_gray_terracotta",
                "cyan_terracotta","purple_terracotta","blue_terracotta","brown_terracotta","green_terracotta",
                "red_terracotta","black_terracotta");
        var nether=extend(normal,"crimson_nylium","warped_nylium","soul_soil");
        var rose=extend(normal,"netherrack","soul_sand","soul_soil");
        var azalea=extend(normal,"clay");
        var out=new HashMap<Integer,Set<Integer>>();
        group(out,normal,"oak_sapling","spruce_sapling","birch_sapling","jungle_sapling","acacia_sapling",
                "cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling","short_grass","fern",
                "bush","red_shrub","dandelion","golden_dandelion","torchflower","poppy","blue_orchid",
                "allium","azure_bluet","red_tulip","orange_tulip","white_tulip","pink_tulip","oxeye_daisy",
                "cornflower","lily_of_the_valley","sweet_berry_bush","pink_petals","wildflowers",
                "open_eyeblossom","closed_eyeblossom","firefly_bush");
        group(out,dry,"dead_bush","short_dry_grass","tall_dry_grass");
        group(out,nether,"warped_fungus","crimson_fungus","warped_roots","crimson_roots","nether_sprouts");
        group(out,rose,"wither_rose");
        group(out,azalea,"azalea","flowering_azalea");
        return Map.copyOf(out);
    }
    static boolean handles(int state){return SUPPORTS.containsKey(R.blockType(state));}
    static boolean ordinarySupportType(int soil){return NORMAL.contains(soil);}
    static boolean supportedTypes(int plant,int soil){
        var supports=SUPPORTS.get(plant);
        return supports!=null&&supports.contains(soil);
    }
    static boolean invalid(int state,BlockPos p,LivePlayWorld world){
        var support=world.state(p.offset(0,-1,0));
        // Missing owner is not known invalid soil and must not destroy the plant.
        return support.isPresent()&&!supportedTypes(R.blockType(state),R.blockType(support.getAsInt()));
    }
}
