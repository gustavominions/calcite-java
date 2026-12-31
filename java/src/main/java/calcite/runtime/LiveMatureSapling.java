package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.StockLiveTreePlan;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldgenRandom;
import java.io.IOException;
import java.util.*;

/** The ordinary native tree-grower selection, limited to the configured
 * dry stock feature families with an exact live-region journal. */
final class LiveMatureSapling {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final StockLiveTreePlan planner;
    LiveMatureSapling(LivePlayWorld world,LiveBlockUpdates blocks,StockLiveTreePlan planner){
        this.world=world;this.blocks=blocks;this.planner=planner;
    }
    private static calcite.world.BlockPos pos(BlockPos p){return new calcite.world.BlockPos(p.x(),p.y(),p.z());}
    static boolean supports(int state){return StockLiveTreePlan.source(state);}
    void tick(int state,BlockPos at,java.util.random.RandomGenerator source)throws IOException{
        if(!(source instanceof StockLevelRandom random))return;
        var prior=random.snapshot();var cursor=WorldgenRandom.Legacy.fromState(prior);
        if(cursor.nextInt(7)!=0){random.commitTreeState(prior,cursor.snapshot());return;}
        int type=R.blockType(state);
        String sapling=R.blockName(type).substring(10);
        String feature=null,mega=null;BlockPos root=at;
        var plants=new ArrayList<calcite.world.BlockPos>();
        // Native growTree first draws its weighted mega list when nonempty,
        // then searches the four south-east/north-west offsets in order.
        if(sapling.equals("spruce_sapling"))mega=cursor.nextInt(2)==0?"mega_spruce":"mega_pine";
        else if(sapling.equals("jungle_sapling")){cursor.nextInt(1);mega="mega_jungle_tree";}
        else if(sapling.equals("dark_oak_sapling")){cursor.nextInt(1);mega="dark_oak";}
        else if(sapling.equals("pale_oak_sapling")){cursor.nextInt(1);mega="pale_oak_bonemeal";}
        if(mega!=null){
            for(int dx:new int[]{0,-1})for(int dz:new int[]{0,-1}){
                if(!plants.isEmpty())continue;
                var p=at.offset(dx,0,dz);var four=new ArrayList<calcite.world.BlockPos>();boolean matches=true;
                for(int[] offset:new int[][]{{0,0},{1,0},{0,1},{1,1}}){
                    var n=p.offset(offset[0],0,offset[1]);var found=world.state(n);
                    if(found.isEmpty())return; // prior held state is not guessed as air
                    if(R.blockType(found.getAsInt())!=type)matches=false;four.add(pos(n));
                }
                if(matches){root=p;plants.addAll(four);feature=mega;}
            }
        }
        if(plants.isEmpty()){
            // Native flower selection reads the actual 5x3x5. The dry
            // planner also denies every flower/alternate provider branch.
            for(int x=-2;x<=2;x++)for(int y=-1;y<=1;y++)for(int z=-2;z<=2;z++)
                if(world.state(at.offset(x,y,z)).isEmpty())return;
            feature=switch(sapling){
                case "oak_sapling" -> cursor.nextInt(10)<9?"oak":"fancy_oak";
                case "birch_sapling" -> one(cursor,"birch");
                case "spruce_sapling" -> one(cursor,"spruce");
                case "jungle_sapling" -> one(cursor,"jungle_tree_no_vine");
                case "acacia_sapling" -> one(cursor,"acacia");
                case "cherry_sapling" -> one(cursor,"cherry");
                default -> null; // dark/pale oak has no single-tree list
            };
            if(feature==null){random.commitTreeState(prior,cursor.snapshot());return;}
            plants.add(pos(at));
        }
        if(!StockLiveTreePlan.supported(feature))return; // unsupported decorated mega
        var prepared=world.prepareStockLiveTree(planner,feature,root,plants,cursor.snapshot());
        if(prepared.isEmpty())return;
        // The single level stream is advanced only across a held actual
        // source and a fully verified feature journal; ordinary effects
        // run through existing terrain and edge notice owners.
        world.commitStockLiveTree(prepared.orElseThrow(),random,prior,blocks);
    }
    private static String one(WorldgenRandom.Legacy random,String feature){random.nextInt(1);return feature;}
}
