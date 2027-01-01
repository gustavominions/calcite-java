package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import java.util.Objects;
import java.util.function.IntUnaryOperator;
import java.util.random.RandomGenerator;

/** Bounded real stone-rooted stock dripstone random transfer producer.
 * No extrapolation to growth, mud, shaped drip paths or unsupported roots. */
final class LiveStockDripstone {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone")),
            EMPTY=R.blockStates().decode(new StringTag("minecraft:cauldron")),WATER_CAULDRON=R.blockTypeId("minecraft:water_cauldron"),
            POINTED=R.blockTypeId("minecraft:pointed_dripstone"),
            WATER_BLOCK=R.blockTypeId("minecraft:water"),LAVA_BLOCK=R.blockTypeId("minecraft:lava");
    private LiveColdIcicle coldIcicles;
    private LiveSulfurSpike sulfurSpikes;
    private LiveDrySpeleothemGrowth pointedGrowth;
    void bindPointedGrowth(){pointedGrowth=new LiveDrySpeleothemGrowth(LiveDrySpeleothemGrowth.Profile.POINTED,world,fluids,kind);}
    void bindSulfurSpikes(){sulfurSpikes=new LiveSulfurSpike(world,fluids,kind);}
    void bindColdIcicles(){coldIcicles=new LiveColdIcicle(world,fluids,kind);}
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    LiveStockDripstone(LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.world=Objects.requireNonNull(world);this.fluids=Objects.requireNonNull(fluids);this.kind=Objects.requireNonNull(kind);
    }
    private static boolean dryDownPointed(int state){
        if(state<0||state>=R.blockStates().size()||R.blockType(state)!=POINTED)return false;
        String text=R.commandText(state);
        return !text.contains("thickness=tip_merge,")&&text.contains("vertical_direction=down,")&&text.contains("waterlogged=false");
    }
    static boolean dryDownTip(int state){return dryDownPointed(state)&&R.commandText(state).contains("thickness=tip,");}
    /** Native find_tip most=11; -1 known no tip within its bound, -2 unsupported geometry. */
    static int tipOffset(int root,IntUnaryOperator below){
        for(int i=0;i<11;i++){
            int s=i==0?root:below.applyAsInt(i);
            if(!dryDownPointed(s))return -2;
            if(dryDownTip(s))return i;
        }
        return -1;
    }
    static boolean receives(int state,boolean water){
        return state==EMPTY||water&&R.blockType(state)==WATER_CAULDRON;
    }
    static boolean transfers(float value,boolean water){return value<(water?.17578125f:.05859375f);}
    static int delay(int distance){if(distance<1||distance>10)throw new IllegalArgumentException("drip distance");return 50+distance;}
    /** Native consumes transfer and growth draws even where a known stock
     * stone-rooted geometry terminates transfer; growth stops at stone. */
    private static boolean noTransfer(RandomGenerator random){random.nextFloat();random.nextFloat();return true;}
    boolean tick(int state,BlockPos at,RandomGenerator random){
        if(sulfurSpikes!=null&&LiveSulfurSpike.handles(state))return sulfurSpikes.tick(state,at,random);
        if(coldIcicles!=null&&LiveColdIcicle.handles(state))return coldIcicles.tick(state,at,random);
        if(pointedGrowth!=null&&pointedGrowth.tick(state,at,random))return true;
        // Same-type downward dry chain, top rooted under ordinary stone. Native
        // growth immediately rejects this exact support before any further draw.
        if(!dryDownPointed(state)||world.state(at).orElse(-1)!=state||world.state(at.offset(0,1,0)).orElse(-1)!=STONE)return false;
        var source=world.state(at.offset(0,2,0));if(source.isEmpty())return false;
        var liquid=fluids.liquid(source.getAsInt());
        if(!liquid.source()){
            int block=R.blockType(source.getAsInt());
            // Positively known air or a plain flowing water/lava block: no
            // source fluid, so native never looks for its tip on transfer.
            return fluids.air(source.getAsInt())||block==WATER_BLOCK||block==LAVA_BLOCK?noTransfer(random):false;
        }
        boolean water=fluids.waterType(liquid.id());if(!water&&liquid.id()!=fluids.lavaFluid())return false;
        int offset=tipOffset(state,i->world.state(at.offset(0,-i,0)).orElse(-1));
        if(offset==-2)return false;
        if(offset==-1){
            // Eleven known same-type non-tips: native bounded find_tip
            // cannot transfer; stone also rejects growth. Both draws remain.
            return noTransfer(random);
        }
        BlockPos tip=at.offset(0,-offset,0);
        // Every scanned block is positively held and air until the first
        // acceptable stock cauldron. No inference through shaped blocks.
        BlockPos target=null;int targetState=-1,distance=0;
        for(int i=1;i<11;i++){
            var pos=tip.offset(0,-i,0);var cell=world.state(pos);if(cell.isEmpty())return false;
            int s=cell.getAsInt();
            if(receives(s,water)){target=pos;targetState=s;distance=i;break;}
            if(s==STONE)return noTransfer(random); // positively solid to render
            if(!fluids.air(s))return false;
        }
        if(target==null)return noTransfer(random); // all ten positively held and clear
        float value=random.nextFloat(); // native maybeTransferFluid
        if(transfers(value,water)){
            fluids.event(tip,1504,0);
            world.scheduleBlock(kind.applyAsInt(targetState),target,delay(distance),0);
        }
        random.nextFloat(); // native growth draw; stone cannot take that growth
        return true;
    }
}
