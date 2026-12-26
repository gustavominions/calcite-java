package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;

/** Native MultifaceBlock shape: retain untouched faces, remove only a lost notified one. */
final class LiveMultifaceSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String[] KINDS={"glow_lichen","resin_clump","sculk_vein"};
    private static final int[][][] STATES=new int[KINDS.length][2][64];
    private record Cell(int kind,int wet,int mask){}
    private static final Map<Integer,Cell> CELLS=new HashMap<>();
    static{
        for(int kind=0;kind<KINDS.length;kind++)for(int wet=0;wet<2;wet++)for(int mask=0;mask<64;mask++){
            var props=new HashMap<String,Tag>();
            props.put("waterlogged",new StringTag(Boolean.toString(wet!=0)));
            for(var d:Direction.values())props.put(d.name().toLowerCase(java.util.Locale.ROOT),
                    new StringTag(Boolean.toString((mask&(1<<d.ordinal()))!=0)));
            int state=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+KINDS[kind]),
                    "properties",new CompoundTag(props))));
            STATES[kind][wet][mask]=state;
            CELLS.put(state,new Cell(kind,wet,mask));
        }
    }

    private LiveMultifaceSupport(){}
    static boolean handles(int state){return CELLS.containsKey(state);}
    static int state(int kind,boolean wet,int mask){return STATES[kind][wet?1:0][mask];}
    static int mask(int state){return CELLS.get(state).mask;}

    /** -1 is unknown held geometry; 0 is native absent/no remaining face. */
    static int updated(int state,Direction direction,IntSupplier attachment){
        var here=CELLS.get(state);
        if(here.mask==0)return 0;
        int bit=1<<direction.ordinal();
        if((here.mask&bit)==0)return state;
        int attaches=attachment.getAsInt();
        if(attaches<0)return -1;
        if(attaches!=0)return state;
        int fewer=here.mask&~bit;
        return fewer==0?0:STATES[here.kind][here.wet][fewer];
    }
    static int updated(int state,BlockPos pos,Direction direction,int neighbor,LiveFluidWorld fluids){
        return updated(state,direction,()->{
            var side=direction.move(pos);
            if(fluids.growingPlantSupport(side,neighbor,direction.opposite())<0)return -1;
            return fluids.vineFace(neighbor,direction.opposite());
        });
    }
}
