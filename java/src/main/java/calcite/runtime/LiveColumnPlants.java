package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.*;
import java.io.IOException;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Stock cactus and sugar-cane growth plus the native one-tick support recheck. */
final class LiveColumnPlants {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int CACTUS=R.blockTypeId("minecraft:cactus"),CANE=R.blockTypeId("minecraft:sugar_cane"),
            FROSTED=R.blockTypeId("minecraft:frosted_ice");
    private static final Set<Integer> CANE_SOIL=types("coarse_dirt","dirt","grass_block","moss_block","mud",
            "muddy_mangrove_roots","mycelium","pale_moss_block","podzol","red_sand","rooted_dirt","sand","suspicious_sand");
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private LiveColumnPlants(){}
    private static Set<Integer> types(String... names){
        return java.util.Arrays.stream(names).map(n->R.blockTypeId("minecraft:"+n))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    static boolean handles(int state){return state>=0&&(R.blockType(state)==CACTUS||R.blockType(state)==CANE);}
    private static final class Missing extends RuntimeException{
        Missing(){super(null,null,false,false);}
    }
    private static final Missing MISSING=new Missing();
    private static int known(int state){if(state<0)throw MISSING;return state;}

    /** Unknown detached neighbors are neither air nor proof of lost support. */
    static int survives(int state,BlockPos at,ToIntFunction<BlockPos> blocks,LiveFluidWorld fluids){
        int type=R.blockType(state);
        try {
            if(type==CACTUS){
                var pos=new calcite.world.BlockPos(at.x(),at.y(),at.z());
                return VanillaColumnTick.cactusSurvives(pos,p->known(blocks.applyAsInt(new BlockPos(p.x(),p.y(),p.z()))),
                        s->fluids.solid(s)||fluids.liquid(s).id()==fluids.lavaFluid(),fluids::liquidBlock)?1:0;
            }
            var below=at.offset(0,-1,0);
            int support=R.blockType(known(blocks.applyAsInt(below)));
            if(support==CANE)return 1;
            if(!CANE_SOIL.contains(support))return 0;
            for(var dir:SIDES){
                int n=known(blocks.applyAsInt(dir.move(below)));
                if(fluids.liquid(n).id()==fluids.waterFluid()||R.blockType(n)==FROSTED)return 1;
            }
            return 0;
        }catch(Missing unavailable){return -1;}
    }
    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld fluids,RandomGenerator random)throws IOException{
        return tick(state,at,level,world,fluids,random,false);
    }
    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld fluids,RandomGenerator random,boolean stockReads)throws IOException{
        if(!handles(state))return false;
        var own=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(own.isEmpty())return true;
        int min=own.get().world().minY(),max=own.get().world().maxYExclusive();
        var reads=LiveStockColumnReads.begin(stockReads,state,at,level,world,random);
        try {
            var body=VanillaColumnTick.tick(state,new calcite.world.BlockPos(at.x(),at.y(),at.z()),p->{
                        if(p.y()<min||p.y()>=max)return 0;
                        var where=new BlockPos(p.x(),p.y(),p.z());int value=world.state(where).orElse(-1);
                        return known(reads==null?value:reads.note(where,value));
                    },s->fluids.solid(s)||fluids.liquid(s).id()==fluids.lavaFluid(),fluids::liquidBlock,random);
            if(reads!=null)reads.finish();
            for(var edit:body){
                var p=edit.pos();
                var target=new BlockPos(p.x(),p.y(),p.z());
                if(edit.flags()==260){
                    if(!target.equals(at)||!world.advanceStockColumnAge(at,state,edit.state()))break;
                }else if(world.replace(target,edit.state(),edit.flags()).isEmpty()){
                    // Native grow_cane/grow_cactus ignores the upper
                    // setter's false result at the actual build ceiling
                    // and still advances/resets the existing source age.
                    // All other editor/owner/guard refusals still stop.
                    if(reads==null||!reads.knownUpperHeightMiss(target))break;
                }
            }
        }catch(Missing unavailable){/* retry on a later random tick */}
        return true;
    }
}
