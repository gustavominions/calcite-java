package calcite.runtime;

import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.*;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;

/** Native BigDripleafBlock/BigDripleafStemBlock shape and stem survival. */
final class LiveBigDripleaf {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int LEAF=R.blockTypeId("minecraft:big_dripleaf"),STEM=R.blockTypeId("minecraft:big_dripleaf_stem");
    private static final Set<Integer> SUPPORT=Set.of("clay","coarse_dirt","dirt","farmland","grass_block","moss_block","mud",
            "muddy_mangrove_roots","mycelium","podzol","rooted_dirt").stream().map(n->R.blockTypeId("minecraft:"+n)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Map<Integer,Integer> LEAF_TO_STEM=conversions();
    private LiveBigDripleaf(){}
    static boolean leaf(int state){return state>=0&&R.blockType(state)==LEAF;}
    static boolean stem(int state){return state>=0&&R.blockType(state)==STEM;}
    static boolean handles(int state){return leaf(state)||stem(state);}
    static boolean supports(int state){return state>=0&&SUPPORT.contains(R.blockType(state));}
    static int survives(int state,IntSupplier belowState,IntSupplier aboveState){
        int below=belowState.getAsInt();if(below<0)return -1;
        if(!stem(state))return leaf(below)||stem(below)||supports(below)?1:0;
        int above=aboveState.getAsInt();if(above<0)return -1;
        return (stem(below)||supports(below))&&(stem(above)||leaf(above))?1:0;
    }
    static int stemFor(int leaf){return LEAF_TO_STEM.get(leaf);}
    private static Map<Integer,Integer> conversions(){
        var map=new java.util.HashMap<Integer,Integer>();
        for(String facing:java.util.List.of("north","south","east","west"))for(String wet:java.util.List.of("true","false")){
            var stem=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:big_dripleaf_stem"),
                    "properties",new CompoundTag(Map.of("facing",new StringTag(facing),"waterlogged",new StringTag(wet))))));
            for(String tilt:java.util.List.of("none","unstable","partial","full")){
                int leaf=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:big_dripleaf"),
                        "properties",new CompoundTag(Map.of("facing",new StringTag(facing),"waterlogged",new StringTag(wet),"tilt",new StringTag(tilt))))));
                map.put(leaf,stem);
            }
        }
        if(map.size()!=32)throw new IllegalStateException("stock dripleaf variants");return Map.copyOf(map);
    }
}
