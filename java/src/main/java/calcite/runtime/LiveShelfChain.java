package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Native ShelfBlock.onPlace metadata only. Existing ordinary empty dry
 * shelves; no power sensing, item access, placement or removal lifecycle. */
final class LiveShelfChain {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final List<String> WOODS=List.of("acacia","bamboo","birch","cherry","crimson","dark_oak",
            "jungle","mangrove","oak","pale_oak","spruce","warped","poplar");
    private static final List<String> PARTS=List.of("unconnected","right","center","left");
    private static final int UNCONNECTED=0,RIGHT=1,CENTER=2,LEFT=3,MAX_CHAIN=3;
    private static final Direction[] FACINGS={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private record Meta(int wood,int facing,boolean powered,int part){}
    private static final Meta[] META=new Meta[R.blockStates().size()];
    private static final int[][][][] STATES=new int[WOODS.size()][FACINGS.length][2][4];
    static {
        for(int w=0;w<WOODS.size();w++)for(int f=0;f<FACINGS.length;f++)for(int p=0;p<2;p++)for(int t=0;t<4;t++){
            int id=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+WOODS.get(w)+"_shelf"),
                    "properties",new CompoundTag(Map.of("facing",new StringTag(FACINGS[f].name().toLowerCase(Locale.ROOT)),
                            "powered",new StringTag(Boolean.toString(p!=0)),"side_chain",new StringTag(PARTS.get(t)),
                            "waterlogged",new StringTag("false"))))));
            STATES[w][f][p][t]=id;META[id]=new Meta(w,f,p!=0,t);
        }
    }
    private final LivePlayWorld world;
    LiveShelfChain(LivePlayWorld world){this.world=world;}
    private static Meta meta(int s){return s<0||s>=META.length?null:META[s];}
    /** Only a state write already owning both variants of the very same dry
     * shelf at the same facing, with an authored power property change and
     * no externally supplied link. It does not decide that power. */
    static boolean source(int before,int requested,int flags){
        var a=meta(before);var b=meta(requested);
        return (flags==2||flags==3)&&a!=null&&b!=null&&a.wood()==b.wood()&&a.facing()==b.facing()
                &&a.powered()!=b.powered()&&b.part()==UNCONNECTED&&
                (a.powered()||a.part()==UNCONNECTED);
    }
    private static int withPart(int s,int part){
        var m=Objects.requireNonNull(meta(s));return STATES[m.wood()][m.facing()][m.powered()?1:0][part];
    }
    private static boolean inert(int s){return s==0||s==STONE;}
    static boolean emptyRow(BlockPos p,CompoundTag row){
        var f=row.children();
        var required=Set.of("id","x","y","z","Items","align_items_to_bottom");
        if(!f.keySet().equals(required)){
            var withPacked=new HashSet<String>(required);withPacked.add("keepPacked");
            if(!f.keySet().equals(withPacked)||!new ByteTag((byte)0).equals(f.get("keepPacked")))return false;
        }
        return new StringTag("minecraft:shelf").equals(f.get("id"))
                &&new IntTag(p.x()).equals(f.get("x"))&&new IntTag(p.y()).equals(f.get("y"))&&new IntTag(p.z()).equals(f.get("z"))
                &&f.get("Items") instanceof ListTag items&&items.elementType()==0&&items.elements().isEmpty()
                &&f.get("align_items_to_bottom") instanceof ByteTag align&&(align.value()==0||align.value()==1);
    }
    private static int part(int[] line,int index,int facing){
        if(index<0||index>=line.length)return -1;
        var m=meta(line[index]);return m!=null&&m.powered()&&m.facing()==facing?m.part():-1;
    }
    // Native chain_of, scanning both directions at most two cells, with
    // connection-toward and CENTER checks in the exact original order.
    private static int chainLength(int[] line,int at,int facing){
        int count=1;
        for(int sign:new int[]{1,-1}){
            int toward=sign==1?LEFT:RIGHT;
            for(int i=1;i<MAX_CHAIN;i++){
                int n=part(line,at+i*sign,facing);
                if(n>=0&&(n==CENTER||n==toward))count++;
                if(n<0||n!=CENTER)break;
            }
        }
        return count;
    }
    private static boolean joinsLeft(int p){return p==RIGHT||p==CENTER;}
    private static boolean joinsRight(int p){return p==LEFT||p==CENTER;}
    /** The admitted source is a coherent local chain separated into groups
     * of at most three, no arbitrary saved dangling connection. */
    private static boolean coherent(int[] line,int facing){
        for(int i=0;i<line.length;i++){
            var m=meta(line[i]);
            if(m==null){if(!inert(line[i]))return false;continue;}
            int p=m.part();
            if(!m.powered()||m.facing()!=facing){if(p!=UNCONNECTED)return false;continue;}
            if(joinsLeft(p)&&!joinsRight(part(line,i+1,facing)))return false;
            if(joinsRight(p)&&!joinsLeft(part(line,i-1,facing)))return false;
            if(chainLength(line,i,facing)>MAX_CHAIN)return false;
        }
        return true;
    }
    private static int connectRight(int p){return p==UNCONNECTED||p==LEFT?LEFT:CENTER;}
    private static int connectLeft(int p){return p==UNCONNECTED||p==RIGHT?RIGHT:CENTER;}
    private static int disconnectRight(int p){return p==UNCONNECTED||p==LEFT?UNCONNECTED:RIGHT;}
    private static int disconnectLeft(int p){return p==UNCONNECTED||p==RIGHT?UNCONNECTED:LEFT;}
    record Mutation(BlockPos pos,int before,int publicationBefore,int after,int flags){}
    record Plan(BlockPos root,Direction left,List<Integer> before,List<Integer> after,List<Mutation> writes){
        Plan{before=List.copyOf(before);after=List.copyOf(after);writes=List.copyOf(writes);}
        int finalState(){return after.get(3);}
    }
    private static BlockPos offset(BlockPos root,Direction left,int i){
        var p=root;
        for(int j=0;j<Math.abs(i);j++)p=(i<0?left.opposite():left).move(p);
        return p;
    }
    private static void changePart(int[] line,int i,int to,BlockPos root,Direction left,List<Mutation> writes){
        int before=line[i],after=withPart(before,to);
        if(before!=after){line[i]=after;writes.add(new Mutation(offset(root,left,i-3),before,before,after,3));}
    }
    /** The original state write is already seen by native onPlace; nested
     * neighbor writes publish first and its nested center write supersedes
     * the outer center publication. No shell callbacks are admitted here. */
    static Plan projection(BlockPos root,int expected,int requested,int flags,List<Integer> snapshot){
        if(!source(expected,requested,flags)||snapshot.size()!=7||snapshot.get(3)!=expected)return null;
        var m=meta(requested);int facing=m.facing();Direction left=FACINGS[(facing+1)%4];
        int[] line=snapshot.stream().mapToInt(Integer::intValue).toArray();
        if(!coherent(line,facing))return null;
        line[3]=requested;
        var writes=new ArrayList<Mutation>(3);
        int l=part(line,4,facing),r=part(line,2,facing);
        if(m.powered()){
            int leftCount=l>=0?chainLength(line,4,facing):0;
            int rightCount=r>=0?chainLength(line,2,facing):0;
            int p=UNCONNECTED,total=1;
            if(leftCount>0&&total+leftCount<=MAX_CHAIN){
                p=connectLeft(p);changePart(line,4,connectRight(l),root,left,writes);total+=leftCount;
            }
            if(rightCount>0&&total+rightCount<=MAX_CHAIN){
                p=connectRight(p);changePart(line,2,connectLeft(r),root,left,writes);
            }
            line[3]=withPart(requested,p);
        }else{
            if(l>=0)changePart(line,4,disconnectRight(l),root,left,writes);
            if(r>=0)changePart(line,2,disconnectLeft(r),root,left,writes);
        }
        if(!coherent(line,facing))return null;
        int after=line[3];boolean superseded=after!=requested;
        writes.add(new Mutation(root,expected,superseded?requested:expected,after,superseded?3:flags));
        return new Plan(root,left,snapshot,Arrays.stream(line).boxed().toList(),writes);
    }
    /** Read the actual held dry, coherent and empty line. A shell of inert
     * air/stone excludes any nonlocal/redstone/shape receiver or extra BE. */
    Plan held(BlockPos root,int expected,int requested,int flags){
        if(!source(expected,requested,flags)||!world.stablePassiveSupport())return null;
        var left=FACINGS[(meta(requested).facing()+1)%4];
        var line=new ArrayList<Integer>(7);
        var positions=new HashSet<BlockPos>();
        for(int i=-3;i<=3;i++){
            var p=offset(root,left,i);
            if(!p.chunk().equals(root.chunk()))return null;
            int s=world.state(p).orElse(-1);if(meta(s)==null&&!inert(s))return null;
            var row=world.blockEntity(p);
            if(meta(s)!=null){
                if(row.isEmpty()||!emptyRow(p,row.get())||!world.uniqueBlockEntity(p,row.get()))return null;
            }else if(row.isPresent())return null;
            line.add(s);positions.add(p);
        }
        var plan=projection(root,expected,requested,flags,line);
        if(plan==null)return null;
        for(var write:plan.writes()){
            for(var d:Direction.values()){
                var n=write.pos();
                for(int distance=1;distance<=2;distance++){
                    n=d.move(n);
                    if(!n.chunk().equals(root.chunk()))return null;
                    if(positions.contains(n))continue;
                    int s=world.state(n).orElse(-1);
                    if(!inert(s)||world.blockEntity(n).isPresent())return null;
                }
            }
        }
        return plan;
    }
}
