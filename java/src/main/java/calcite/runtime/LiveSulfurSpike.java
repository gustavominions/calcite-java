package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.BlockStateSyntax;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.function.IntUnaryOperator;
import java.util.random.RandomGenerator;

/** Native dry ordinary SpeleothemBlock growth, with exact bounded shape continuations
 * in a held local sulfur column. No falling, fluid or dynamic support path. */
final class LiveSulfurSpike {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int SPIKE=R.blockTypeId("minecraft:sulfur_spike"),
            SULFUR=R.blockStates().decode(new StringTag("minecraft:sulfur")),
            STONE=R.blockStates().decode(new StringTag("minecraft:stone")),
            DEFAULT=R.blockStates().decode(new StringTag("minecraft:sulfur_spike"));
    private static final Set<Integer> AIR=Set.of(R.blockTypeId("minecraft:air"),R.blockTypeId("minecraft:cave_air"),
            R.blockTypeId("minecraft:void_air"));
    private static final List<String> THICK=List.of("tip","tip_merge","frustum","middle","base");
    private static final int[][] DRY=states();
    private static int[][] states(){
        var result=new int[2][THICK.size()];
        String text=R.commandText(DEFAULT);
        for(int i=0;i<2;i++)for(int j=0;j<THICK.size();j++){
            result[i][j]=BlockStateSyntax.parse(R,text.replaceFirst("thickness=[^,\\]]+","thickness="+THICK.get(j))
                    .replaceFirst("vertical_direction=[^,\\]]+","vertical_direction="+(i==1?"down":"up"))
                    .replace("waterlogged=true","waterlogged=false"),false).state();
        }
        return result;
    }
    static boolean handles(int s){return s>=0&&R.blockType(s)==SPIKE;}
    private static boolean air(int s){return s>=0&&AIR.contains(R.blockType(s));}
    private static boolean sturdy(int s){return s==SULFUR||s==STONE;}
    private static boolean dry(int s){
        for(var row:DRY)for(int state:row)if(s==state)return true;
        return false;
    }
    private static boolean toward(int s,boolean down){for(int state:DRY[down?1:0])if(s==state)return true;return false;}
    private static boolean tip(int s,boolean down){return s==DRY[down?1:0][0];}
    private static int thick(int s){for(var row:DRY)for(int i=0;i<row.length;i++)if(row[i]==s)return i;return -1;}
    private static boolean supports(int[] cells,int i){
        int s=cells[i],base=i+(toward(s,true)?-1:1);
        return base>=0&&base<cells.length&&(sturdy(cells[base])||toward(cells[base],toward(s,true)));
    }
    private static int shape(int[] cells,int i){
        int s=cells[i];boolean down=toward(s,true);int d=down?1:-1;int front=cells[i+d];
        int t=toward(front,!down)?(thick(s)==1||thick(front)==1?1:0):
                !toward(front,down)?0:thick(front)<=1?2:toward(cells[i-d],down)?3:4;
        return DRY[down?1:0][t];
    }
    record Change(BlockPos pos,int before,int after,int flags){}
    record Growth(BlockPos root,List<Integer> before,boolean down,List<Change> changes){
        Growth{before=List.copyOf(before);changes=List.copyOf(changes);}
    }
    private static final class Column{
        final BlockPos root;final int[] cells;final List<Change> changes=new ArrayList<>();
        Column(BlockPos root,List<Integer> before){this.root=root;cells=before.stream().mapToInt(Integer::intValue).toArray();}
        void write(int i,int after,int flags){
            int before=cells[i];if(before==after)return;
            cells[i]=after;changes.add(new Change(root.offset(0,1-i,0),before,after,flags));
            // Inert air shell: only the ordinary vertical speleothem
            // shape callbacks can change a neighbor on this receipt.
            for(int j:new int[]{i+1,i-1})if(j>0&&j<cells.length-1&&dry(cells[j])){
                if(!supports(cells,j))throw new IllegalStateException("dry spike lost support");
                int changed=shape(cells,j);if(changed!=cells[j])write(j,changed,2);
            }
        }
        boolean canGrow(int i,boolean down){
            int past=cells[i+(down?1:-1)];return air(past)||tip(past,!down);
        }
        void growTo(int i,boolean down){
            int to=i+(down?1:-1);
            int there=cells[to];
            if(tip(there,!down)){
                int stalactite=down?i:to,stalagmite=down?to:i;
                write(stalactite,DRY[1][1],3);
                write(stalagmite,DRY[0][1],3);
            }else if(air(there))write(to,DRY[down?1:0][0],3);
        }
        void growBelow(int tip){
            for(int i=tip+1;i<=tip+10;i++){
                int s=cells[i];
                if(tip(s,false)&&canGrow(i,false)){growTo(i,false);return;}
                int under=cells[i+1];
                if(sturdy(under)||toward(under,false)){growTo(i+1,false);return;}
            }
        }
    }
    private static boolean canonical(int[] cells){
        for(int i=0;i<cells.length;i++){
            int s=cells[i];
            if(air(s)||sturdy(s))continue;
            if(!dry(s)||i==0||i==cells.length-1||!supports(cells,i)||shape(cells,i)!=s)return false;
        }
        return true;
    }
    static Growth growth(BlockPos root,List<Integer> before,boolean down){
        if(before.size()!=16)return null;
        var column=new Column(root,before);var cells=column.cells;
        if(!canonical(cells)||cells[0]!=SULFUR||!toward(cells[1],true))return null;
        // Native find_tip most=2, free hanging and canTipGrow.
        int t=tip(cells[1],true)?1:tip(cells[2],true)?2:-1;
        if(t>=0&&column.canGrow(t,true)){
            if(down)column.growTo(t,true);else column.growBelow(t);
        }
        return new Growth(root,before,down,column.changes);
    }
    static boolean valid(Growth plan){return plan!=null&&plan.equals(growth(plan.root(),plan.before(),plan.down()));}
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    LiveSulfurSpike(LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.world=world;this.fluids=fluids;this.kind=kind;
    }
    private boolean shell(BlockPos p){
        for(var d:calcite.game.FlowingFluid.Direction.values())if(d.ordinal()>=2){
            var at=d.move(p);
            int s=world.state(at).orElse(-1);
            if(!at.chunk().equals(p.chunk())||s<0||!fluids.air(s))return false;
        }
        return true;
    }
    boolean tick(int state,BlockPos at,RandomGenerator random){
        if(!handles(state))return false;
        if(!dry(state)||world.state(at).orElse(-1)!=state||!world.stablePassiveSupport()
                ||world.hasBlockTick(kind.applyAsInt(state),at))return true;
        int above=world.state(at.offset(0,1,0)).orElse(-1);
        if(above<0)return true;
        // An upward or non-start downward block consumes just the single
        // native gate, with no grow call. Stone-rooted starts likewise.
        if(toward(state,false)||toward(above,true)||above==STONE){
            random.nextFloat();return true;
        }
        if(above!=SULFUR)return true;
        var before=new ArrayList<Integer>(16);
        for(int i=0;i<16;i++){
            var p=at.offset(0,1-i,0);int s=world.state(p).orElse(-1);
            if(s<0||(!air(s)&&!sturdy(s)&&!dry(s))||dry(s)&&world.hasBlockTick(kind.applyAsInt(s),p))return true;
            before.add(s);
        }
        var up=growth(at,before,false);var down=growth(at,before,true);
        if(up==null||down==null)return true;
        try{
            for(var g:List.of(down,up)){
                for(var change:g.changes())if(!shell(change.pos()))return true;
                if(!world.canCommitStockSulfurSpike(g))return true;
            }
            if(random.nextFloat()>=.011377778F)return true;
            int[] cells=before.stream().mapToInt(Integer::intValue).toArray();
            int t=tip(cells[1],true)?1:tip(cells[2],true)?2:-1;
            if(t<0||!air(cells[t+1])&&!tip(cells[t+1],false))return true;
            var plan=random.nextBoolean()?down:up;
            if(!plan.changes().isEmpty()&&!world.commitStockSulfurSpike(plan))
                throw new IOException("held sulfur spike changed after preflight");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        return true;
    }
}
