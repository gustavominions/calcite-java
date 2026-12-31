package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.BlockStateSyntax;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.function.IntSupplier;

/** Ordinary sapling randomTick and advanceTree's initial stage. Mature configured
 * feature growth is admitted only by an exact live feature owner. */
final class LiveSaplingGrowth {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<String> SAPLINGS=Set.of("oak_sapling","spruce_sapling","birch_sapling","jungle_sapling",
        "acacia_sapling","cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling");
    private static final java.util.BitSet ORDINARY=ordinaryTypes();
    private static final int[] STAGED=staged();
    private static java.util.BitSet ordinaryTypes(){
        var mask=new java.util.BitSet(R.blockTypeCount());
        for(String n:SAPLINGS)mask.set(R.blockTypeId("minecraft:"+n));
        return mask;
    }
    private static final int MANGROVE=R.blockTypeId("minecraft:mangrove_propagule");
    private static final int DARK=R.blockTypeId("minecraft:dark_oak_sapling"),PALE=R.blockTypeId("minecraft:pale_oak_sapling");
    private static String name(int state){return R.blockName(R.blockType(state)).substring(10);}
    private static int[] staged(){
        int[] result=new int[R.blockStates().size()];java.util.Arrays.fill(result,-1);
        for(int s=0;s<result.length;s++){
            String text=R.commandText(s),name=name(s);
            if((SAPLINGS.contains(name)||name.equals("mangrove_propagule")&&text.contains("hanging=false"))&&text.contains("stage=0"))
                result[s]=BlockStateSyntax.parse(R,text.replace("stage=0","stage=1"),false).state();
        }
        return result;
    }
    private static boolean standing(int state){return state>=0&&state<STAGED.length&&R.blockType(state)==MANGROVE&&!LiveMangroveSupport.hanging(state);}
    static boolean transition(int before,int after){return before>=0&&before<STAGED.length&&after>=0&&STAGED[before]==after;}
    static int next(int state){return state>=0&&state<STAGED.length?STAGED[state]:-1;}
    static boolean ordinary(int state){return state>=0&&state<STAGED.length&&ORDINARY.get(R.blockType(state));}

    private static boolean bright(LivePlayWorld world,BlockPos at,boolean sky,IntSupplier darken){
        return at.x()<-30000000||at.z()<-30000000||at.x()>=30000000||at.z()>=30000000||
                sky&&world.light(at,true)-darken.getAsInt()>=9||world.light(at,false)>=9;
    }

    /** Draw order in random_ticks.block_tick differs for propagules: standing
     * propagules draw regardless of brightness, like native MangrovePropaguleBlock. */
    static boolean tick(int state,BlockPos at,LivePlayWorld world,boolean sky,IntSupplier skyDarken,RandomGenerator random)throws IOException{
        return tick(state,at,world,sky,skyDarken,random,null);
    }
    static boolean tick(int state,BlockPos at,LivePlayWorld world,boolean sky,IntSupplier skyDarken,RandomGenerator random,LiveMatureSapling mature)throws IOException{
        boolean normal=ordinary(state);
        if(!normal&&!standing(state))return false; // hanging propagule already has an age tick
        var lightAt=at.offset(0,1,0);
        int stage=next(state);
        if(stage<0){
            if(mature!=null&&LiveMatureSapling.supports(state)&&random instanceof StockLevelRandom){
                if(bright(world,lightAt,sky,skyDarken))mature.tick(state,at,random);
                return true;
            }
            int type=R.blockType(state);
            if(type!=DARK&&type!=PALE||!bright(world,lightAt,sky,skyDarken))return true;
            // Native dark/pale oak have no single-tree list. A mature
            // isolated sapling can make the full no-tree attempt, with its
            // exact chance and weighted mega-list draw, once the full
            // candidate quadrants and flower-read area are present.
            for(int x=-2;x<=2;x++)for(int y=-1;y<=1;y++)for(int z=-2;z<=2;z++)
                if(world.state(at.offset(x,y,z)).isEmpty())return true;
            for(int dx:new int[]{0,-1})for(int dz:new int[]{0,-1}){
                boolean all=true;
                for(int ox=0;ox<=1;ox++)for(int oz=0;oz<=1;oz++)
                    if(R.blockType(world.state(at.offset(dx+ox,0,dz+oz)).orElseThrow())!=type)all=false;
                if(all)return true; // positive mega tree feature owner not yet available
            }
            if(random.nextInt(7)==0)random.nextInt(1);
            return true;
        }
        // No random advancement from a detached/unwritable stage; the
        // physical FULL cell and original state are checked first.
        if(normal&&!bright(world,lightAt,sky,skyDarken))return true;
        if(!world.stockPlantCell(at,stage))return true;
        if(random.nextInt(7)==0&&!world.advanceStockSapling(at,state,stage))
            throw new IOException("held sapling stage advance lost its source");
        return true;
    }
    private LiveSaplingGrowth(){}
}
