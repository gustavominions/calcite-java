package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkProperties;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;

/** Native stock MossyCarpetBlock survival and four retained/created side facts. */
final class LivePaleMossCarpet {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private static final String[] NAMES={"north","east","south","west"},VALUES={"none","low","tall"};
    private static final int[] POW={1,3,9,27},STATES=new int[162];
    private static final Map<Integer,Integer> CODES=new HashMap<>();
    static{
        for(int code=0;code<STATES.length;code++){
            var props=new HashMap<String,Tag>();
            props.put("bottom",new StringTag(Boolean.toString(base(code))));
            for(int i=0;i<4;i++)props.put(NAMES[i],new StringTag(VALUES[side(code,i)]));
            int id=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:pale_moss_carpet"),
                    "properties",new CompoundTag(props))));
            STATES[code]=id;CODES.put(id,code);
        }
    }

    private LivePaleMossCarpet(){}
    private static boolean base(int code){return code>=81;}
    private static int side(int code,int i){return (code%81/POW[i])%3;}
    static int state(int code){return STATES[code];}
    static int code(int state){return CODES.getOrDefault(state,-1);}
    static boolean handles(int state){return CODES.containsKey(state);}

    /** -1 means an unavailable/dynamic input, not a known invalid face. */
    static int updated(int state,IntSupplier belowState,IntSupplier aboveState,ToIntFunction<Direction> attachment){
        int code=code(state),below=belowState.getAsInt();
        if(below<0)return -1;
        int bc=code(below);boolean bottom=base(code);
        if(bottom?ChunkProperties.vanilla26_4_1().air(below):bc<0||!base(bc))return 0;
        int result=bottom?81:0,aboveCode=-2;
        for(int i=0;i<4;i++){
            int attaches=attachment.applyAsInt(SIDES[i]);
            if(attaches<0)return -1;
            int next=attaches==0?0:bottom?1:side(code,i);
            if(next==1){
                if(aboveCode==-2){
                    int above=aboveState.getAsInt();
                    if(above<0)return -1;
                    aboveCode=code(above);
                }
                if(aboveCode>=0&&!base(aboveCode)&&side(aboveCode,i)!=0)next=2;
                // Native also applies the below-side guard after the possible
                // low→tall upgrade, but not when entering this branch as tall.
                if(!bottom&&bc>=0&&side(bc,i)==0)next=0;
            }
            result+=next*POW[i];
        }
        return result==0?0:STATES[result];
    }
    static int updated(int state,BlockPos pos,LivePlayWorld world,LiveFluidWorld fluids){
        return updated(state,()->world.state(pos.offset(0,-1,0)).orElse(-1),
                ()->world.state(pos.offset(0,1,0)).orElse(-1),direction->{
                    var beside=direction.move(pos);
                    int support=world.state(beside).orElse(-1);
                    if(support<0)return -1;
                    // Existing static attachment facts implement native FULL
                    // OR full-collision face; dynamic support stays unknown.
                    if(fluids.growingPlantSupport(beside,support,direction.opposite())<0)return -1;
                    return fluids.vineFace(support,direction.opposite());
                });
    }
}
