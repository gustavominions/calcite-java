package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import java.util.Map;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import java.util.random.RandomGenerator;

/** Native IcicleBlock.randomTick: only the known dry, cold, ordinary
 * packed-ice-rooted growth column. Never creates a falling block or drop. */
final class LiveColdIcicle {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int ICICLE=R.blockTypeId("minecraft:icicle"),
            MAGMA=R.blockTypeId("minecraft:magma_block"),
            PACKED=R.blockStates().decode(new StringTag("minecraft:packed_ice")),
            STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final List<String> THICKNESS=List.of("tip","frustum","middle","base");
    private static final int[][][] STATES=states();
    // Native make: default attached=false and dry, with tip/down.
    private static final int NEW_TIP=id(false,"tip",true);
    private static int[][][] states(){
        var result=new int[2][2][4];
        for(int a=0;a<2;a++)for(int d=0;d<2;d++)for(int t=0;t<4;t++){
            var props=new CompoundTag(Map.of("attached",new StringTag(Boolean.toString(a!=0)),
                    "thickness",new StringTag(THICKNESS.get(t)),
                    "vertical_direction",new StringTag(d!=0?"down":"up"),
                    "waterlogged",new StringTag("false")));
            result[a][d][t]=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:icicle"),"properties",props)));
        }
        return result;
    }
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    LiveColdIcicle(LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.world=world;this.fluids=fluids;this.kind=kind;
    }
    private static int id(boolean attached,String thickness,boolean down){
        return STATES[attached?1:0][down?1:0][THICKNESS.indexOf(thickness)];
    }
    static boolean handles(int s){return s>=0&&s<R.blockStates().size()&&R.blockType(s)==ICICLE;}
    private static boolean dryDown(int s){return handles(s)&&R.commandText(s).contains("vertical_direction=down,waterlogged=false");}
    private static boolean dryUpTip(int s){return s==id(true,"tip",false)||s==id(false,"tip",false);}
    private static String thickness(int n,int i){
        return i==n-1?"tip":i==n-2?"frustum":i==0?"base":"middle";
    }
    static boolean canonical(List<Integer> chain){
        if(chain.isEmpty()||chain.size()>5)return false;
        for(int i=0;i<chain.size();i++)if(chain.get(i)!=id(i==0,thickness(chain.size(),i),true))return false;
        return true;
    }
    record Change(BlockPos pos,int before,int after,int flags){}
    record Growth(BlockPos root,List<Integer> chain,int target,List<Change> changes){
        Growth{chain=List.copyOf(chain);changes=List.copyOf(changes);}
    }
    static Growth growth(BlockPos root,List<Integer> chain,int target){
        int n=chain.size();
        if(n<1||n>=5||!canonical(chain)||target<0)return null;
        var changes=new ArrayList<Change>(3);
        changes.add(new Change(root.offset(0,-n,0),target,NEW_TIP,3));
        // Native SHAPE_SPELEOTHEM propagates from the new tip back up
        // the column; all other properties of the old blocks survive.
        for(int i=n-1;i>=0;i--){
            int after=id(i==0,thickness(n+1,i),true);
            if(after!=chain.get(i))changes.add(new Change(root.offset(0,-i,0),chain.get(i),after,2));
        }
        return new Growth(root,chain,target,changes);
    }
    static boolean valid(Growth plan){
        return plan!=null&&plan.equals(growth(plan.root(),plan.chain(),plan.target()));
    }
    private boolean cold(BlockPos p){
        // The pinned vanilla #melts_icicle_above tag contains only magma_block.
        int a=world.state(p.offset(0,-1,0)).orElse(-1),b=world.state(p.offset(0,-2,0)).orElse(-1);
        return a>=0&&b>=0&&R.blockType(a)!=MAGMA&&R.blockType(b)!=MAGMA&&world.light(p,false)<=4;
    }
    private boolean shell(BlockPos p){
        return airAt(p.offset(1,0,0))&&airAt(p.offset(-1,0,0))&&airAt(p.offset(0,0,1))&&airAt(p.offset(0,0,-1));
    }
    private boolean airAt(BlockPos p){
        int s=world.state(p).orElse(-1);return s>=0&&fluids.air(s);
    }
    boolean tick(int state,BlockPos p,RandomGenerator random){
        if(!handles(state))return false;
        // This binding is activated only for the ordinary Overworld, where
        // water does not evaporate. Hot and falling paths remain unowned.
        if(!dryDown(state)||R.commandText(state).contains("tip_merge")||
                world.state(p).orElse(-1)!=state||!world.stablePassiveSupport()||!cold(p)
                ||world.hasBlockTick(kind.applyAsInt(state),p))return true;
        int above=world.state(p.offset(0,1,0)).orElse(-1);
        if(dryDown(above)) {
            // An actual cold continuation cannot be a stalactite start.
            // It still consumes the native growth gate.
            if(R.commandText(state).contains("attached=false"))random.nextFloat();
            return true;
        }
        if(above==STONE){
            if(R.commandText(state).contains("attached=true"))random.nextFloat();
            return true;
        }
        if(above!=PACKED)return true;
        var chain=new ArrayList<Integer>(5);
        for(int i=0;i<5;i++){
            var at=p.offset(0,-i,0);int s=world.state(at).orElse(-1);
            if(!dryDown(s)||!cold(at)||!shell(at)||world.hasBlockTick(kind.applyAsInt(s),at))return true;
            chain.add(s);
            if(R.commandText(s).contains("thickness=tip,"))break;
        }
        if(!canonical(chain))return true;
        if(chain.size()==5){
            random.nextFloat();return true; // native find_tip(4) cannot see the fifth tip
        }
        var destination=p.offset(0,-chain.size(),0);
        int there=world.state(destination).orElse(-1);
        if(there<0||!shell(destination)||!cold(destination))return true;
        // An opposite tip passes canTipGrow, but native grow_to's false
        // merge flag does not modify either tip. A full inert block fails
        // canTipGrow before the bounded integer draw.
        boolean air=fluids.air(there),opposite=dryUpTip(there);
        if(!air&&!opposite&&there!=STONE&&there!=PACKED)return true;
        // The next cell below a new tip must also be known ordinary
        // air/solid, before we consume the actual random prefix.
        if(air){
            int under=world.state(destination.offset(0,-1,0)).orElse(-1);
            if(under<0||!fluids.air(under)&&under!=STONE&&under!=PACKED)return true;
        }
        // The actual terrain editor must also own every proposed state:
        // in particular an opaque or malformed entity row at an air cell
        // is not a growth destination. Refuse this before drawing.
        try{
            var plan=air?growth(p,chain,there):null;
            if(air&&!world.canCommitColdIcicle(plan,fluids))return true;
            if(random.nextFloat()>=0.011377778F||!air&&!opposite)return true;
            random.nextInt(1); // Native grow_icicle always consumes this draw.
            if(air&&!world.commitColdIcicle(plan,fluids))
                throw new IOException("held icicle growth source changed after proof");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        return true;
    }
}
