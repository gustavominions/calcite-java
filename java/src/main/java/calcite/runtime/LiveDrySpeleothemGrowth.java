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

/** Shared native dry speleothem growth and vertical shape continuations.
 * Pointed dripstone additionally owns its no-receiver transfer prefix. */
final class LiveDrySpeleothemGrowth {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone")),
            WATER=R.blockStates().decode(new StringTag("minecraft:water"));
    private static final Set<Integer> AIR=Set.of(R.blockTypeId("minecraft:air"),R.blockTypeId("minecraft:cave_air"),
            R.blockTypeId("minecraft:void_air"));
    private static final List<String> THICK=List.of("tip","tip_merge","frustum","middle","base");
    enum Profile {
        SULFUR("sulfur_spike","sulfur",false,2,16),
        POINTED("pointed_dripstone","dripstone_block",true,7,23);
        final int type,roof,limit,rows;
        final boolean dripstone;
        final int[][] dry;
        Profile(String name,String roof,boolean dripstone,int limit,int rows){
            this.type=R.blockTypeId("minecraft:"+name);
            this.roof=R.blockStates().decode(new StringTag("minecraft:"+roof));
            this.dripstone=dripstone;this.limit=limit;this.rows=rows;
            int def=R.blockStates().decode(new StringTag("minecraft:"+name));
            this.dry=states(def);
        }
        boolean handles(int s){return s>=0&&R.blockType(s)==type;}
        boolean sturdy(int s){return s==roof||s==STONE;}
        boolean dry(int s){for(var row:dry)for(int state:row)if(s==state)return true;return false;}
        boolean toward(int s,boolean down){for(int state:dry[down?1:0])if(s==state)return true;return false;}
        boolean tip(int s,boolean down){return s==dry[down?1:0][0];}
        int thick(int s){for(var row:dry)for(int i=0;i<row.length;i++)if(row[i]==s)return i;return -1;}
        boolean supports(int[] cells,int i){
            int s=cells[i],base=i+(toward(s,true)?-1:1);
            return base>=0&&base<cells.length&&(sturdy(cells[base])||toward(cells[base],toward(s,true)));
        }
        int shape(int[] cells,int i){
            int s=cells[i];boolean down=toward(s,true);int d=down?1:-1;int front=cells[i+d];
            int t=toward(front,!down)?(thick(s)==1||thick(front)==1?1:0):
                !toward(front,down)?0:thick(front)<=1?2:toward(cells[i-d],down)?3:4;
            return dry[down?1:0][t];
        }
        boolean canonical(int[] cells){
            for(int i=0;i<cells.length;i++){
                int s=cells[i];
                if(air(s)||sturdy(s))continue;
                if(!dry(s)||i==0||i==cells.length-1||!supports(cells,i)||shape(cells,i)!=s)return false;
            }
            return true;
        }
        int tipIndex(int[] cells){
            for(int i=1;i<=limit;i++){
                if(tip(cells[i],true))return i;
                if(!toward(cells[i],true))break;
            }
            return -1;
        }
        boolean grows(int[] cells,int t){return t>=0&&(air(cells[t+1])||tip(cells[t+1],false));}
    }
    private static int[][] states(int def){
        var result=new int[2][THICK.size()];String text=R.commandText(def);
        for(int i=0;i<2;i++)for(int j=0;j<THICK.size();j++){
            result[i][j]=BlockStateSyntax.parse(R,text.replaceFirst("thickness=[^,\\]]+","thickness="+THICK.get(j))
                    .replaceFirst("vertical_direction=[^,\\]]+","vertical_direction="+(i==1?"down":"up"))
                    .replace("waterlogged=true","waterlogged=false"),false).state();
        }
        return result;
    }
    private static boolean air(int s){return s>=0&&AIR.contains(R.blockType(s));}
    record Change(BlockPos pos,int before,int after,int flags){}
    record Growth(Profile profile,BlockPos root,int source,List<Integer> before,boolean down,List<Change> changes){
        Growth{before=List.copyOf(before);changes=List.copyOf(changes);}
    }
    private static final class Column{
        final Profile p;final BlockPos root;final int[] cells;final List<Change> changes=new ArrayList<>();
        Column(Profile profile,BlockPos root,List<Integer> before){
            p=profile;this.root=root;cells=before.stream().mapToInt(Integer::intValue).toArray();
        }
        void write(int i,int after,int flags){
            int before=cells[i];if(before==after)return;
            cells[i]=after;changes.add(new Change(root.offset(0,1-i,0),before,after,flags));
            // Held air shell: only the native vertical same-kind shape
            // continuation is reachable from these dry stock writes.
            for(int j:new int[]{i+1,i-1})if(j>0&&j<cells.length-1&&p.dry(cells[j])){
                if(!p.supports(cells,j))throw new IllegalStateException("dry speleothem lost support");
                int changed=p.shape(cells,j);if(changed!=cells[j])write(j,changed,2);
            }
        }
        boolean canGrow(int i,boolean down){
            int past=cells[i+(down?1:-1)];return air(past)||p.tip(past,!down);
        }
        void growTo(int i,boolean down){
            int to=i+(down?1:-1),there=cells[to];
            if(p.tip(there,!down)){
                int stalactite=down?i:to,stalagmite=down?to:i;
                write(stalactite,p.dry[1][1],3);write(stalagmite,p.dry[0][1],3);
            }else if(air(there))write(to,p.dry[down?1:0][0],3);
        }
        boolean growBelow(int tip){
            for(int i=tip+1;i<=tip+10;i++){
                int s=cells[i];
                if(p.tip(s,false)&&canGrow(i,false)){growTo(i,false);return true;}
                int under=cells[i+1];
                if(p.sturdy(under)||p.toward(under,false)){growTo(i+1,false);return true;}
                if(p.dripstone&&!air(s)){
                    if(p.sturdy(s))return true; // native canDripThrough full inert block
                    // Native positional collision-shape drip test not owned by
                    // this dry scalar column. Do not infer it from block name.
                    return false;
                }
            }
            return true;
        }
    }
    static Growth growth(Profile profile,BlockPos root,int source,List<Integer> before,boolean down){
        if(before.size()!=profile.rows||profile.dripstone&&source!=WATER||!profile.dripstone&&source!=-1)return null;
        var column=new Column(profile,root,before);var cells=column.cells;
        if(!profile.canonical(cells)||cells[0]!=profile.roof||!profile.toward(cells[1],true))return null;
        int t=profile.tipIndex(cells);
        if(profile.grows(cells,t)){
            if(down)column.growTo(t,true);
            else if(!column.growBelow(t))return null;
        }
        return new Growth(profile,root,source,before,down,column.changes);
    }
    static boolean valid(Growth plan){return plan!=null&&plan.equals(growth(plan.profile(),plan.root(),plan.source(),plan.before(),plan.down()));}
    private final Profile profile;
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    LiveDrySpeleothemGrowth(Profile profile,LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.profile=profile;this.world=world;this.fluids=fluids;this.kind=kind;
    }
    private boolean shell(BlockPos p){
        for(var d:calcite.game.FlowingFluid.Direction.values())if(d.ordinal()>=2){
            var at=d.move(p);int s=world.state(at).orElse(-1);
            if(!at.chunk().equals(p.chunk())||s<0||!fluids.air(s))return false;
        }
        return true;
    }
    private void noGrowth(RandomGenerator random){
        if(profile.dripstone)random.nextFloat(); // transfer prefix
        random.nextFloat();
    }
    /** False preserves earlier ordinary dripstone transfer owner and all
     * unsupported state fallbacks. Sulfur handles its own existing fence. */
    boolean tick(int state,BlockPos at,RandomGenerator random){
        var p=profile;
        if(!p.handles(state))return false;
        if(!p.dry(state)||world.state(at).orElse(-1)!=state||!world.stablePassiveSupport()
                ||world.hasBlockTick(kind.applyAsInt(state),at))return !p.dripstone;
        int above=world.state(at.offset(0,1,0)).orElse(-1);
        if(above<0)return !p.dripstone;
        if(p.toward(state,false)||p.toward(above,true)){
            noGrowth(random);return true;
        }
        if(above==STONE){
            if(p.dripstone)return false; // existing cauldron producer retains ownership
            noGrowth(random);return true;
        }
        if(above!=p.roof)return !p.dripstone;
        int source=-1;
        if(p.dripstone){
            source=world.state(at.offset(0,2,0)).orElse(-1);
            if(air(source)){noGrowth(random);return true;} // neither source transfer nor growth
            if(source!=WATER)return false;
        }
        // 23 pointed cells cover native transfer's maximum 11-tip + 10
        // lower receive search, as well as growth's 7-tip + 10 lower scan.
        // Known dry air/stone/same-kind only => no fluid/cauldron/mud target.
        var before=new ArrayList<Integer>(p.rows);
        for(int i=0;i<p.rows;i++){
            var pos=at.offset(0,1-i,0);int s=world.state(pos).orElse(-1);
            if(s<0||(!air(s)&&!p.sturdy(s)&&!p.dry(s))||p.dry(s)&&world.hasBlockTick(kind.applyAsInt(s),pos))return !p.dripstone;
            before.add(s);
        }
        var up=growth(p,at,source,before,false);var down=growth(p,at,source,before,true);
        if(up==null||down==null)return !p.dripstone;
        try{
            for(var g:List.of(down,up)){
                for(var change:g.changes())if(!shell(change.pos()))return !p.dripstone;
                if(!world.canCommitStockSpeleothem(g))return !p.dripstone;
            }
            if(p.dripstone)random.nextFloat(); // actual maybeTransferFluid draw, no possible receiver
            if(random.nextFloat()>=.011377778F)return true;
            int[] cells=before.stream().mapToInt(Integer::intValue).toArray();
            if(!p.grows(cells,p.tipIndex(cells)))return true;
            var plan=random.nextBoolean()?down:up;
            if(!plan.changes().isEmpty()&&!world.commitStockSpeleothem(plan))
                throw new IOException("held speleothem changed after preflight");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        return true;
    }
}
