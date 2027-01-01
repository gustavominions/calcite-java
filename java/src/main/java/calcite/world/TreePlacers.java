package calcite.world;

import java.util.Map;
import java.util.Set;
import static calcite.world.CarverProviders.IntDraw;

/** The two immutable placer variants in worldgen.trees. No input tree or
 * provider JSON survives decoding, and no placement RNG is sampled here. */
final class TreePlacers {
    private TreePlacers() {}
    sealed interface Trunk permits BasicTrunk,Bending,Upwards,CherryTrunk,PoplarTrunk {}
    enum BasicTrunk implements Trunk { STRAIGHT,FORKING,GIANT,MEGA_JUNGLE,DARK_OAK,FANCY }
    record Bending(int minLeaves,IntDraw bend) implements Trunk {}
    record Upwards(IntDraw steps,float chance,IntDraw length,Set<String> through) implements Trunk {}
    record CherryTrunk(IntDraw count,IntDraw horizontal,int startMin,int startMax,IntDraw end) implements Trunk {}
    record PoplarTrunk(IntDraw above,IntDraw branches) implements Trunk {}

    enum LeafKind { BLOB,BUSH,FANCY,JUNGLE,ACACIA,DARK_OAK,SPRUCE,PINE,MEGA_PINE,RANDOM_SPREAD,CHERRY,POPLAR }
    sealed interface Leaf permits Fixed,Sampled,Spread,CherryLeaf,PoplarLeaf {
        LeafKind kind();
        int height(WorldgenRandom r,int treeHeight);
    }
    record Fixed(LeafKind kind,int value) implements Leaf {
        public int height(WorldgenRandom r,int treeHeight){return value;}
    }
    record Sampled(LeafKind kind,IntDraw value) implements Leaf {
        public int height(WorldgenRandom r,int treeHeight){
            int n=value.draw(r);return kind==LeafKind.SPRUCE?Math.max(4,treeHeight-n):n;
        }
    }
    record Spread(IntDraw value,int attempts) implements Leaf {
        public LeafKind kind(){return LeafKind.RANDOM_SPREAD;}
        public int height(WorldgenRandom r,int treeHeight){return value.draw(r);}
    }
    record CherryLeaf(IntDraw value,float wide,float corner,float hanging,float extension) implements Leaf {
        public LeafKind kind(){return LeafKind.CHERRY;}
        public int height(WorldgenRandom r,int treeHeight){return value.draw(r);}
    }
    record PoplarLeaf(IntDraw value,float sideHole) implements Leaf {
        public LeafKind kind(){return LeafKind.POPLAR;}
        public int height(WorldgenRandom r,int treeHeight){return value.draw(r);}
    }
    static Trunk trunk(Map<?,?> raw,FeatureFacts facts){
        String id=kind(raw);
        return switch(id){
            case "minecraft:straight_trunk_placer" -> BasicTrunk.STRAIGHT;
            case "minecraft:forking_trunk_placer" -> BasicTrunk.FORKING;
            case "minecraft:giant_trunk_placer" -> BasicTrunk.GIANT;
            case "minecraft:mega_jungle_trunk_placer" -> BasicTrunk.MEGA_JUNGLE;
            case "minecraft:dark_oak_trunk_placer" -> BasicTrunk.DARK_OAK;
            case "minecraft:fancy_trunk_placer" -> BasicTrunk.FANCY;
            case "minecraft:bending_trunk_placer" -> new Bending(raw.containsKey("min_height_for_leaves")
                    ?integer(raw,"min_height_for_leaves",1,Integer.MAX_VALUE):1,provider(raw,"bend_length",1,64));
            case "minecraft:upwards_branching_trunk_placer" -> new Upwards(provider(raw,"extra_branch_steps",1,Integer.MAX_VALUE),
                    TreeDecorators.chance(raw,"place_branch_per_log_probability"),provider(raw,"extra_branch_length",0,Integer.MAX_VALUE),
                    Set.copyOf(facts.resolve("block",raw.get("can_grow_through"))));
            case "minecraft:cherry_trunk_placer" -> {
                var count=provider(raw,"branch_count",1,3);var horizontal=provider(raw,"branch_horizontal_length",2,16);
                var offset=SurfaceAssets.map(raw.get("branch_start_offset_from_top"));
                int lo=integer(offset,"min_inclusive",-16,0),hi=integer(offset,"max_inclusive",-16,0);
                if(hi<=lo)throw new IllegalArgumentException("cherry branch starts require at least two offsets");
                yield new CherryTrunk(count,horizontal,lo,hi,provider(raw,"branch_end_offset_from_top",-16,16));
            }
            case "minecraft:poplar_trunk_placer" -> new PoplarTrunk(provider(raw,"trunk_height_above_branches",0,8),
                    provider(raw,"branch_amount",1,4));
            default -> throw new UnsupportedOperationException("tree trunk or root placer not yet ported: "+id);
        };
    }
    static Leaf leaf(Map<?,?> raw){
        String id=kind(raw);
        return switch(id){
            case "minecraft:blob_foliage_placer" -> new Fixed(LeafKind.BLOB,integer(raw,"height",0,16));
            case "minecraft:bush_foliage_placer" -> new Fixed(LeafKind.BUSH,integer(raw,"height",0,16));
            case "minecraft:fancy_foliage_placer" -> new Fixed(LeafKind.FANCY,integer(raw,"height",0,16));
            case "minecraft:jungle_foliage_placer" -> new Fixed(LeafKind.JUNGLE,integer(raw,"height",0,16));
            case "minecraft:acacia_foliage_placer" -> new Fixed(LeafKind.ACACIA,0);
            case "minecraft:dark_oak_foliage_placer" -> new Fixed(LeafKind.DARK_OAK,4);
            case "minecraft:spruce_foliage_placer" -> new Sampled(LeafKind.SPRUCE,provider(raw,"trunk_height",0,24));
            case "minecraft:pine_foliage_placer" -> new Sampled(LeafKind.PINE,provider(raw,"height",0,24));
            case "minecraft:mega_pine_foliage_placer" -> new Sampled(LeafKind.MEGA_PINE,provider(raw,"crown_height",0,24));
            case "minecraft:random_spread_foliage_placer" -> new Spread(provider(raw,"foliage_height",1,512),integer(raw,"leaf_placement_attempts",0,256));
            case "minecraft:cherry_foliage_placer" -> new CherryLeaf(provider(raw,"height",4,16),TreeDecorators.chance(raw,"wide_bottom_layer_hole_chance"),
                    TreeDecorators.chance(raw,"corner_hole_chance"),TreeDecorators.chance(raw,"hanging_leaves_chance"),
                    TreeDecorators.chance(raw,"hanging_leaves_extension_chance"));
            case "minecraft:poplar_foliage_placer" -> new PoplarLeaf(provider(raw,"height",5,16),TreeDecorators.chance(raw,"side_hole_chance"));
            default -> throw new UnsupportedOperationException("tree foliage placer not yet ported: "+id);
        };
    }
    static int integer(Map<?,?> raw,String key,int lo,int hi){
        int n=SurfaceAssets.i(raw.get(key));
        if(n<lo||n>hi)throw new IllegalArgumentException(key+" outside tree codec range");return n;
    }
    private static IntDraw provider(Map<?,?> raw,String key,int lo,int hi){return CarverProviders.integer(raw.get(key),lo,hi).sample();}
    private static String kind(Map<?,?> raw){return ClimateRouter.qualified(SurfaceAssets.text(raw.get("type")));}
}
