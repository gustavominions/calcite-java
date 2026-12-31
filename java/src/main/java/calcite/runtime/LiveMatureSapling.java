package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.StockLiveTreePlan;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldgenRandom;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;

/** The ordinary native tree-grower selection, limited to the configured
 * dry stock feature families with an exact live-region journal. */
final class LiveMatureSapling {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final StockLiveTreePlan planner;
    private record Quad(BlockPos root,List<calcite.world.BlockPos> plants){}
    private static final class Unheld extends RuntimeException{Unheld(){super(null,null,false,false);}}
    LiveMatureSapling(LivePlayWorld world,LiveBlockUpdates blocks,StockLiveTreePlan planner){
        this.world=world;this.blocks=blocks;this.planner=planner;
    }
    private static calcite.world.BlockPos pos(BlockPos p){return new calcite.world.BlockPos(p.x(),p.y(),p.z());}
    private static BlockPos pos(calcite.world.BlockPos p){return new BlockPos(p.x(),p.y(),p.z());}
    static boolean supports(int state){return StockLiveTreePlan.source(state);}
    private static String sapling(int state){return R.blockName(R.blockType(state)).substring(10);}

    // Native findTwoByTwoSaplingPos, west/north candidates and the
    // four reads within each candidate in source order.
    private Quad pair(int state,BlockPos at){
        int type=R.blockType(state);
        for(int dx:new int[]{0,-1})for(int dz:new int[]{0,-1}){
            var p=at.offset(dx,0,dz);var four=new ArrayList<calcite.world.BlockPos>();boolean matches=true;
            for(int[] offset:new int[][]{{0,0},{1,0},{0,1},{1,1}}){
                var n=p.offset(offset[0],0,offset[1]);var found=world.state(n);
                if(found.isEmpty())throw new Unheld(); // no implicit ticket/air
                if(R.blockType(found.getAsInt())!=type)matches=false;four.add(pos(n));
            }
            if(matches)return new Quad(p,List.copyOf(four));
        }
        return null;
    }
    /** The existing dry feature owner cannot run flower/bee or unheld
     * provider branches, even if the selected plain sapling can age. */
    private boolean flowerFree(BlockPos at){
        for(int x=-2;x<=2;x++)for(int y=-1;y<=1;y++)for(int z=-2;z<=2;z++){
            var found=world.state(at.offset(x,y,z));
            if(found.isEmpty()||planner.flower(found.getAsInt()))return false;
        }
        return true;
    }
    private static String mega(String sapling,WorldgenRandom.Legacy cursor){
        return switch(sapling){
            case "spruce_sapling" -> cursor.nextInt(2)==0?"mega_spruce":"mega_pine";
            case "jungle_sapling" -> one(cursor,"mega_jungle_tree");
            case "dark_oak_sapling" -> one(cursor,"dark_oak");
            case "pale_oak_sapling" -> one(cursor,"pale_oak_bonemeal");
            default -> null;
        };
    }
    private static String single(String sapling,WorldgenRandom.Legacy cursor){
        return switch(sapling){
            case "oak_sapling" -> cursor.nextInt(10)<9?"oak":"fancy_oak";
            case "birch_sapling" -> one(cursor,"birch");
            case "spruce_sapling" -> one(cursor,"spruce");
            case "jungle_sapling" -> one(cursor,"jungle_tree_no_vine");
            case "acacia_sapling" -> one(cursor,"acacia");
            case "cherry_sapling" -> one(cursor,"cherry");
            case "poplar_sapling" -> switch(cursor.nextInt(3)){case 0->"red_poplar";case 1->"orange_poplar";default->"yellow_poplar";};
            case "azalea","flowering_azalea" -> one(cursor,"azalea_tree");
            default -> null; // dark/pale oak has no single-tree list
        };
    }
    void tick(int state,BlockPos at,java.util.random.RandomGenerator source)throws IOException{
        if(StockLiveTreePlan.azalea(state)||!(source instanceof StockLevelRandom random))return;
        var prior=random.snapshot();var cursor=WorldgenRandom.Legacy.fromState(prior);
        if(cursor.nextInt(7)!=0){random.commitTreeState(prior,cursor.snapshot());return;}
        grow(state,at,random,prior,cursor,p->true);
    }

    /** Ordinary BoneMealItem.growCrop for the same supported saplings:
     * validity draws normal/mega BEFORE the double-literal success test.
     * Native age-only and failed growth are still accepted uses. */
    boolean meal(int state,BlockPos at,StockLevelRandom random,int minY,int maxY,Predicate<BlockPos> allowed)throws IOException{
        if(!supports(state)||world.state(at).orElse(-1)!=state||!allowed.test(at)||!world.stockPlantCell(at,state))return false;
        String name=sapling(state);
        // Native AzaleaBlock validity differs from SaplingBlock: no
        // weighted draw until the growth chance succeeds. A valid shrub
        // has its shortest tree base+2 within the world and EMPTY fluid
        // above it, including a dry non-air obstruction.
        if(StockLiveTreePlan.azalea(state)){
            int top=at.y()+planner.shortestHeight(name)+2;
            if(top<minY||top>=maxY||!planner.dry(world.state(at.offset(0,1,0)).orElse(-1)))return false;
            var prior=random.snapshot();var cursor=WorldgenRandom.Legacy.fromState(prior);
            if(!((double)cursor.nextFloat()<0.45)){random.commitTreeState(prior,cursor.snapshot());return true;}
            return grow(state,at,random,prior,cursor,allowed);
        }
        if(!flowerFree(at))return false;
        var prior=random.snapshot();var cursor=WorldgenRandom.Legacy.fromState(prior);
        String tree=single(name,cursor),large=mega(name,cursor);
        try{
            if(tree==null&&large!=null&&pair(state,at)==null){
                // Native valid-target refusal still consumed its one-entry
                // mega feature draw; no item, particles or edits are due.
                random.commitTreeState(prior,cursor.snapshot());return false;
            }
        }catch(Unheld unavailable){return false;}
        int height=planner.shortestHeight(name);
        if(at.y()+height<minY||at.y()+height>=maxY){
            random.commitTreeState(prior,cursor.snapshot());return false;
        }
        if(!((double)cursor.nextFloat()<0.45)){
            random.commitTreeState(prior,cursor.snapshot());return true;
        }
        int next=LiveSaplingGrowth.next(state);
        if(next>=0){
            if(!world.stockPlantCell(at,next))return false;
            random.commitTreeState(prior,cursor.snapshot());
            if(!world.advanceStockSapling(at,state,next))throw new IOException("meal lost held sapling stage");
            return true;
        }
        return grow(state,at,random,prior,cursor,allowed);
    }

    private boolean grow(int state,BlockPos at,StockLevelRandom random,WorldgenRandom.Legacy.State prior,
            WorldgenRandom.Legacy cursor,Predicate<BlockPos> allowed)throws IOException{
        String name=sapling(state);
        String large=mega(name,cursor),feature=null;
        BlockPos root=at;List<calcite.world.BlockPos> plants=List.of();
        if(large!=null){
            final Quad q;
            try{q=pair(state,at);}catch(Unheld unavailable){return false;}
            if(q!=null){root=q.root;plants=q.plants;feature=large;}
        }
        if(plants.isEmpty()){
            // Native growTree hasFlowers check comes after the mega draw.
            // Neither azalea grower has a flower-specific list. The
            // held sterile planner still checks every source-area cell;
            // a selected flowering shrub is not itself a bee variant.
            if(!StockLiveTreePlan.azalea(state)&&!flowerFree(at))return false;
            feature=single(name,cursor);
            if(feature==null){random.commitTreeState(prior,cursor.snapshot());return true;}
            plants=List.of(pos(at));
        }
        if(!StockLiveTreePlan.supported(feature))return false; // unsupported decorated mega
        var selected=world.prepareStockLiveTree(planner,feature,root,plants,cursor.snapshot());
        if(selected.isEmpty())return false;
        var plan=selected.orElseThrow();
        // A held item never expands its existing border/protection/visible
        // write gate through tree feature or deferred shape scheduling.
        for(var row:plan.edits())if(!allowed.test(pos(row.pos())))return false;
        for(var face:plan.edges()){
            var p=pos(face.pos());if(!allowed.test(p)||!allowed.test(Direction.values()[face.direction()].move(p)))return false;
        }
        return world.commitStockLiveTree(plan,random,prior,blocks);
    }
    private static String one(WorldgenRandom.Legacy random,String feature){random.nextInt(1);return feature;}
}
