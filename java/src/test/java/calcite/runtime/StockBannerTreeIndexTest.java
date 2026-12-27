package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** Actual retained native tree receipt including structural C witness. */
public final class StockBannerTreeIndexTest {
    private static final String END="minecraft:the_end";
    private static final BlockPos KEEP=new BlockPos(17,39,16);
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static int spread(BlockPos p){int h=("banner-"+p.x()+","+p.y()+","+p.z()).hashCode();return h^(h>>>16);}
    private static CompoundTag row(BlockPos at,int color,String name){
        var fields=new HashMap<String,Tag>();
        fields.put("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}));
        if(color!=0)fields.put("color",new StringTag(calcite.wire.ScalarItemStacks.DyeColor.values()[color].saved()));
        if(name!=null)fields.put("name",new StringTag(name));return new CompoundTag(fields);
    }
    static BlockPos at(CompoundTag row){
        int[] p=((IntArrayTag)row.children().get("pos")).value();return new BlockPos(p[0],p[1],p[2]);
    }
    static BlockPos linkedPhysical(){
        for(int x=16;x<32;x++)for(int z=16;z<32;z++){
            var p=new BlockPos(x,39,z);
            if(p.equals(KEEP)||p.equals(new BlockPos(18,39,16))||p.equals(new BlockPos(19,39,16)))continue;
            if((spread(p)&63)==(spread(KEEP)&63))return p;
        }
        throw new AssertionError("no colliding physical banner");
    }
    static ListTag collisionRows(){
        var rows=new ArrayList<Tag>();var extra=linkedPhysical();
        outer:for(int x=0;x<32;x++)for(int z=0;z<32;z++){
            var p=new BlockPos(x,39,z);
            if(p.equals(KEEP)||p.equals(extra)||p.equals(new BlockPos(18,39,16))||p.equals(new BlockPos(19,39,16)))continue;
            if((spread(p)&63)==(spread(KEEP)&63))rows.add(row(p,0,"collision "+x+","+z));
            if(rows.size()==8)break outer;
        }
        eq(rows.size(),8);return new ListTag(10,List.copyOf(rows));
    }
    private static String ref(String key){return key==null?"~":key.substring(7);}
    private static String hashKey(BlockPos p){return "banner-"+p.x()+","+p.y()+","+p.z();}
    private static final class Trace {
        private StockBannerIndex t=StockBannerIndex.read(null);private final boolean emit;
        int step;
        Trace(boolean emit){this.emit=emit;}
        void put(CompoundTag row){
            boolean had=t.get(StockBannerIndex.key(row))!=null;
            t=t.put(row);if(t==null)throw new AssertionError("native put refused");line(had?"=":"+",at(row));
        }
        void remove(CompoundTag row){
            t=t.remove(Set.of(StockBannerIndex.key(row)));if(t==null)throw new AssertionError("native remove refused");line("-",at(row));
        }
        void cold(){
            t=StockBannerIndex.read(t.pack());if(t==null)throw new AssertionError("native cold read refused");line("R",null);
        }
        void line(String op,BlockPos p){
            step++;
            if(!emit)return;
            var line=new StringBuilder("step ").append(step).append(' ').append(op).append(' ');
            if(p==null)line.append('-');else line.append(p.x()).append(',').append(p.y()).append(',').append(p.z());
            line.append(' ').append(t.capacity());
            for(var row:t.rows())line.append(' ').append(ref(StockBannerIndex.key(row)));
            for(var tree:t.trees()){
                line.append(" |").append(tree.bucket());
                for(var n:tree.nodes())line.append(' ').append(ref(n.key())).append(':').append(ref(n.parent()))
                        .append(':').append(ref(n.left())).append(':').append(ref(n.right())).append(':').append(n.red()?1:0);
            }
            System.out.println(line);
        }
    }
    private static void fill(Trace tr,int count,int mask,int target){
        int n=0;
        outer:for(int y=0;y<256;y++)for(int z=0;z<32;z++)for(int x=0;x<32;x++){
            var p=new BlockPos(x,y,z);
            if((spread(p)&mask)!=target||tr.t.get(hashKey(p))!=null)continue;
            tr.put(row(p,1,"tree "+n));
            if(++n==count)break outer;
        }
        eq(n,count);
    }
    private static void drainRoots(Trace tr,int count){
        for(int n=0;n<count&&!tr.t.rows().isEmpty();n++){
            var row=tr.t.trees().isEmpty()?tr.t.rows().getFirst():tr.t.get(tr.t.trees().getFirst().nodes().getFirst().key());
            tr.remove(row);
        }
    }
    private static BlockPos[] tie(){
        var seen=new HashMap<Integer,BlockPos>();var rng=new SplittableRandom(83);
        for(int n=0;n<300000;n++){
            var p=new BlockPos(rng.nextInt(-30_000_000,30_000_001),rng.nextInt(-64,320),rng.nextInt(-30_000_000,30_000_001));
            var old=seen.putIfAbsent(spread(p),p);
            if(old!=null&&!old.equals(p))return new BlockPos[]{old,p};
        }
        throw new AssertionError("no canonical equal-hash pair");
    }
    private static void exercise(boolean emit){
        var tr=new Trace(emit);var col=collisionRows();
        for(var r:col.elements())tr.put((CompoundTag)r);
        var keep=row(KEEP,11,"keep");var alt=row(linkedPhysical(),11,"tree alt");
        tr.put(keep);eq(tr.t.capacity(),32);tr.remove(keep);
        tr.put(keep);eq(tr.t.capacity(),64);tr.remove(keep);
        tr.put(keep);eq(tr.t.listOnly(),false);
        tr.put(alt);tr.remove(keep);tr.put(keep);
        tr.cold();eq(tr.t.listOnly(),true);
        // The actual physical prefix had a 10-key live tree receipt; cold re-read is a list.
        // Change a value without changing any structure.
        var old=tr.t.trees();tr.put(row(KEEP,11,"replacement"));eq(tr.t.trees(),old);
        // Grow past threshold in the same low-64 bin, splitting
        // into both halves, and later through 128→256.
        fill(tr,100,63,spread(KEEP)&63);eq(tr.t.capacity(),256);
        drainRoots(tr,24);
        var rest=new ArrayList<>(tr.t.rows());
        for(int i=1;i<rest.size();i+=3)tr.remove(rest.get(i));
        tr.cold();
        drainRoots(tr,tr.t.rows().size());eq(tr.t.rows().size(),0);
        eq(tr.t.capacity()>0,true);tr.cold();eq(tr.t.capacity(),0);
        // One-sided tree resize, then a later two-sided split.
        var equal=tie();int target=spread(equal[0])&127;
        eq(spread(equal[0]),spread(equal[1]));
        fill(tr,15,127,target);
        tr.put(row(equal[0],2,"hash tie a"));tr.put(row(equal[1],2,"hash tie b"));
        fill(tr,34,127,target);eq(tr.t.capacity(),128);
        fill(tr,48,127,target);eq(tr.t.capacity(),256);
        drainRoots(tr,33);tr.cold();
        // Remove in alternating root/tail order to exercise both
        // fixup sides and native structural untreeify.
        while(!tr.t.rows().isEmpty()){
            if((tr.t.rows().size()&1)==0&&!tr.t.trees().isEmpty())
                tr.remove(tr.t.get(tr.t.trees().getFirst().nodes().getFirst().key()));
            else tr.remove(tr.t.rows().getLast());
        }
        eq(tr.t.rows().size(),0);tr.cold();
        if(!emit)System.out.println("native tree receipt: "+tr.step+" operations, early/tree transitions, replacement, signed hash tie, one/two-sided splits, root/tail removals, cold order");
    }
    public static void main(String[] args){exercise(args.length>0&&args[0].equals("--native-table"));}
}
