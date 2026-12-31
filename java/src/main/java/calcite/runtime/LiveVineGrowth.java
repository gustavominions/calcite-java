package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Native stock VineBlock random spreading and retained-face shape updates. */
final class LiveVineGrowth {
    private static final int[] STATES=new int[32];
    private static final int[] MASKS;
    private static final int FIRST;
    private static final Direction[] DIRECTIONS=Direction.values();
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    static{
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        for(int i=0;i<32;i++){
            var props=new HashMap<String,Tag>();
            for(var d:DIRECTIONS)if(d!=Direction.DOWN)props.put(d.name().toLowerCase(java.util.Locale.ROOT),
                    new StringTag(Boolean.toString((i&bit(d))!=0)));
            STATES[i]=registry.decode(new CompoundTag(Map.of("id",new StringTag("minecraft:vine"),
                    "properties",new CompoundTag(props))));
        }
        FIRST=java.util.Arrays.stream(STATES).min().orElseThrow();
        MASKS=new int[java.util.Arrays.stream(STATES).max().orElseThrow()-FIRST+1];
        java.util.Arrays.fill(MASKS,-1);
        for(int i=0;i<32;i++)MASKS[STATES[i]-FIRST]=i;
    }
    private LiveVineGrowth(){}
    private static int bit(Direction d){return 1<<(d.ordinal()-1);}
    private static int mask(int state){
        int n=state-FIRST;return n>=0&&n<MASKS.length?MASKS[n]:-1;
    }
    static boolean vine(int state){return mask(state)>=0;}
    private static boolean air(int state){return ChunkProperties.vanilla26_4_1().air(state);}
    private static boolean sided(int mask){return (mask&~bit(Direction.UP))!=0;}
    private static Direction clockwise(Direction d){return switch(d){
        case NORTH->Direction.EAST;case EAST->Direction.SOUTH;case SOUTH->Direction.WEST;case WEST->Direction.NORTH;
        default->throw new IllegalArgumentException("not horizontal");
    };}
    private static final class Unknown extends RuntimeException {
        Unknown(){super(null,null,false,false);}
    }
    private static final Unknown UNKNOWN=new Unknown();

    /** Read unavailable inputs as unknown, never as an invented open face. */
    private static int checked(int state){if(state<0)throw UNKNOWN;return state;}
    private static boolean holds(BlockPos p,Direction toward,ToIntFunction<BlockPos> blocks,LiveFluidWorld facts){
        return checked(facts.vineFace(checked(blocks.applyAsInt(p)),toward.opposite()))!=0;
    }
    private static boolean room(BlockPos at,ToIntFunction<BlockPos> blocks){
        int n=0;
        for(int dx=-4;dx<=4;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-4;dz<=4;dz++)
            if(vine(checked(blocks.applyAsInt(at.offset(dx,dy,dz))))&&++n>4)return false;
        return true;
    }
    interface ShapePlot {
        int state(BlockPos pos);
        int attachment(BlockPos pos,int state,Direction face);
    }
    private static boolean shapeHolds(ShapePlot plot,BlockPos pos,Direction toward){
        return checked(plot.attachment(pos,checked(plot.state(pos)),toward.opposite()))!=0;
    }
    /** Native vine_updated and vine_supported, including the separate cached
     * fallback upper read only after a horizontal support check fails. */
    static int updated(int state,BlockPos at,ShapePlot plot) {
        int mask=mask(state);if(mask<0)return state;
        try{
            var above=at.offset(0,1,0);
            if((mask&bit(Direction.UP))!=0&&!shapeHolds(plot,above,Direction.DOWN))
                mask&=~bit(Direction.UP);
            int fallbackUpper=-2;
            for(var d:SIDES)if((mask&bit(d))!=0&&!shapeHolds(plot,d.move(at),d)){
                // canSupportAtFace first checks an inherited face itself.
                int upper=mask(checked(plot.state(above)));
                if(upper>=0&&(upper&bit(d))!=0)continue;
                // getUpdatedState keeps its own lazy fallback upper snapshot.
                if(fallbackUpper==-2)fallbackUpper=mask(checked(plot.state(above)));
                if(fallbackUpper<0||(fallbackUpper&bit(d))==0)mask&=~bit(d);
            }
            return mask==0?0:STATES[mask];
        }catch(Unknown unavailable){return -1;}
    }
    static int updated(int state,BlockPos at,LivePlayWorld world,LiveFluidWorld facts) {
        return updated(state,at,new ShapePlot(){
            public int state(BlockPos pos){return world.state(pos).orElse(-1);}
            public int attachment(BlockPos pos,int s,Direction face){return facts.vineFace(s,face);}
        });
    }
    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld facts,boolean enabled,RandomGenerator random)throws IOException{
        int mask=mask(state);
        if(mask<0)return false;
        if(!enabled||random.nextInt(4)!=0)return true;
        var way=DIRECTIONS[random.nextInt(6)];
        var column=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(column.isEmpty())return true;
        int min=column.get().world().minY(),max=column.get().world().maxYExclusive();
        ToIntFunction<BlockPos> blocks=p->p.y()<min||p.y()>=max?0:checked(world.state(p).orElse(-1));
        try{
            if(way.ordinal()>=2&&(mask&bit(way))==0){
                if(!room(at,blocks))return true;
                var target=way.move(at);
                if(air(blocks.applyAsInt(target))){
                    var cw=clockwise(way);var ccw=clockwise(clockwise(cw));
                    boolean hasCw=(mask&bit(cw))!=0,hasCcw=(mask&bit(ccw))!=0;
                    var c=cw.move(target);var cc=ccw.move(target);
                    if(hasCw&&holds(c,cw,blocks,facts))place(world,target,bit(cw));
                    else if(hasCcw&&holds(cc,ccw,blocks,facts))place(world,target,bit(ccw));
                    else {
                        var back=way.opposite();
                        if(hasCw&&air(blocks.applyAsInt(c))&&holds(cw.move(at),back,blocks,facts))
                            place(world,c,bit(back));
                        else if(hasCcw&&air(blocks.applyAsInt(cc))&&holds(ccw.move(at),back,blocks,facts))
                            place(world,cc,bit(back));
                        else if((double)random.nextFloat()<.05&&holds(target.offset(0,1,0),Direction.UP,blocks,facts))
                            place(world,target,bit(Direction.UP));
                    }
                }else if(holds(target,way,blocks,facts))place(world,at,mask|bit(way));
                return true;
            }
            var above=at.offset(0,1,0);
            if(way==Direction.UP&&above.y()<max){
                if(holds(above,Direction.UP,blocks,facts)){
                    place(world,at,mask|bit(Direction.UP));return true;
                }
                if(air(blocks.applyAsInt(above))){
                    if(!room(at,blocks))return true;
                    int next=mask;
                    for(var d:SIDES)if(random.nextBoolean()||!holds(d.move(above),d,blocks,facts))
                        next&=~bit(d);
                    if(sided(next))place(world,above,next);
                    return true;
                }
            }
            if(at.y()>min){
                var below=at.offset(0,-1,0);int old=blocks.applyAsInt(below);
                int before=air(old)?0:mask(old);
                if(before>=0){
                    int next=before;
                    for(var d:SIDES)if(random.nextBoolean()&&(mask&bit(d))!=0)next|=bit(d);
                    if(next!=before&&sided(next))place(world,below,next);
                }
            }
        }catch(Unknown unavailable){/* detached or dynamic support owner is not available */}
        return true;
    }
    private static void place(LivePlayWorld world,BlockPos at,int mask)throws IOException{
        world.replace(at,STATES[mask],2);
    }
}
