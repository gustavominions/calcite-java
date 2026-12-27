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
        private List<String> frames;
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
        List<String> check(int x,int z){
            var keys=t.rows().stream().filter(r->at(r).x()==x&&at(r).z()==z).map(StockBannerIndex::key).toList();
            t=t.removeOrdered(keys);if(t==null)throw new AssertionError("native group refused");
            line("C",x+","+z,keys);return keys;
        }
        void frame(StockMapScaling.MapData data,BlockPos at){
            eq(data.contents().bannerIndex(),t);readFrames(data);
            line("F",at);
        }
        void coldFrame(StockMapScaling.MapData data){
            t=StockBannerIndex.read(t.pack());eq(data.contents().bannerIndex(),t);
            readFrames(data);line("R",(BlockPos)null);
        }
        private void readFrames(StockMapScaling.MapData data){
            frames=((ListTag)data.contents().frames()).elements().stream().map(raw->{
                var p=at((CompoundTag)raw);return p.x()+","+p.y()+","+p.z();
            }).toList();
        }
        void line(String op,BlockPos p){
            line(op,p==null?"-":p.x()+","+p.y()+","+p.z(),null);
        }
        void line(String op,String at,List<String> checked){
            step++;
            if(!emit)return;
            var line=new StringBuilder("step ").append(step).append(' ').append(op).append(' ').append(at);
            line.append(' ').append(t.capacity());
            for(var row:t.rows())line.append(' ').append(ref(StockBannerIndex.key(row)));
            for(var tree:t.trees()){
                line.append(" |").append(tree.bucket());
                for(var n:tree.nodes())line.append(' ').append(ref(n.key())).append(':').append(ref(n.parent()))
                        .append(':').append(ref(n.left())).append(':').append(ref(n.right())).append(':').append(n.red()?1:0);
            }
            if(checked!=null){
                line.append(" @");for(var key:checked)line.append(' ').append(ref(key));
            }
            if(frames!=null){
                line.append(" #F");for(var frame:frames)line.append(' ').append(frame);
            }
            System.out.println(line);
        }
    }
    record RasterFixture(ListTag raw,List<BlockPos> columns,StockBannerIndex before,StockBannerIndex after,List<String> checked) {}
    static RasterFixture rasterFixture(boolean manySurvivors){
        // Same-bin canonical actual X/Z groups in the stock End
        // sampled predecessor and ordinary pixels. Their y values
        // are all legal and the physical columns have no banners.
        var gone=new ArrayList<CompoundTag>();var columns=new ArrayList<BlockPos>();
        int[][] groups={{16,-16,55,160,190,225},{16,-15,20,25,68,98,130},{16,-14,38,123,173,232},
                };
        for(int i=0;i<groups.length;i++){
            int[] g=groups[i];columns.add(new BlockPos(g[0],0,g[1]));
            for(int k=2;k<g.length;k++)gone.add(row(new BlockPos(g[0],g[k],g[1]),1,"gone "+gone.size()));
        }
        var survivors=new ArrayList<CompoundTag>();
        var rng=new SplittableRandom(719);
        while(survivors.size()<(manySurvivors?12:3)){
            var p=new BlockPos(rng.nextInt(-1000,-800),rng.nextInt(0,256),rng.nextInt(-1000,-800));
            if((spread(p)&63)!=(spread(KEEP)&63)||survivors.stream().anyMatch(r->at(r).equals(p)))continue;
            survivors.add(row(p,0,"survivor "+survivors.size()));
        }
        var candidates=new ArrayList<>(gone);candidates.addAll(survivors);
        for(int seed=0;seed<256;seed++){
            var order=new ArrayList<>(candidates);Collections.shuffle(order,new Random(seed));
            var raw=new ListTag(10,List.copyOf(order));var before=StockBannerIndex.read(raw);
            if(before==null||before.listOnly())continue;
            var tr=new Trace(false);tr.t=before;var dynamic=new ArrayList<String>();var staticOrder=new ArrayList<String>();
            for(var p:columns){
                staticOrder.addAll(before.rows().stream().filter(r->at(r).x()==p.x()&&at(r).z()==p.z())
                        .map(StockBannerIndex::key).toList());
                dynamic.addAll(tr.check(p.x(),p.z()));
            }
            // A static projection of the initial table must be
            // observably wrong. Native removal re-roots a later group.
            if(dynamic.equals(staticOrder)||tr.t.listOnly()==manySurvivors)continue;
            if(manySurvivors){
                var alternate=new ArrayList<>(dynamic);Collections.reverse(alternate);
                if(before.removeOrdered(alternate).equals(tr.t))continue;
            }
            return new RasterFixture(raw,List.copyOf(columns),before,tr.t,List.copyOf(dynamic));
        }
        throw new AssertionError("no dynamic native raster group");
    }
    static ListTag treeToggleRows(int count){
        var rows=new ArrayList<Tag>();var rng=new SplittableRandom(137);
        while(rows.size()<count){
            var p=new BlockPos(rng.nextInt(-1000,-800),rng.nextInt(0,256),rng.nextInt(-1000,-800));
            if((spread(p)&63)!=(spread(KEEP)&63)||rows.stream().anyMatch(r->at((CompoundTag)r).equals(p)))continue;
            rows.add(row(p,0,"remote "+rows.size()));
        }
        return new ListTag(10,List.copyOf(rows));
    }
    /** Exact visible literal boundary fixture. Twelve positions in
     * the actual clicked key's final low-512 bin survive every native
     * resize, then ordinary unique rows bring the source to 256. */
    static ListTag treeBoundaryRows(boolean raster){
        var rows=new ArrayList<Tag>();var seen=new HashSet<BlockPos>();
        int start=raster?-1000:0;
        outer:for(int y=0;y<256;y++)for(int z=start;z<start+16;z++)for(int x=start;x<start+16;x++){
            var p=new BlockPos(x,y,z);
            if((spread(p)&511)!=(spread(KEEP)&511))continue;
            seen.add(p);rows.add(row(p,0,"boundary "+rows.size()));
            if(rows.size()==12)break outer;
        }
        eq(rows.size(),12);
        outer:for(int y=0;y<256;y++)for(int z=start;z<start+16;z++)for(int x=start;x<start+16;x++){
            var p=new BlockPos(x,y,z);if(!seen.add(p))continue;
            rows.add(row(p,0,"boundary "+rows.size()));
            if(rows.size()==256)break outer;
        }
        eq(rows.size(),256);var raw=new ListTag(10,List.copyOf(rows));
        var index=StockBannerIndex.read(raw);eq(index.capacity(),512);eq(index.listOnly(),false);
        var bin=index.trees().stream().filter(t->t.bucket()==(spread(KEEP)&511)).findFirst().orElseThrow();
        eq(bin.nodes().size()>=12,true);return raw;
    }
    private static void boundaryTrace(boolean emit){
        var tr=new Trace(emit);var keep=row(KEEP,11,"keep");
        for(boolean raster:List.of(false,true)){
            for(var raw:treeBoundaryRows(raster).elements())tr.put((CompoundTag)raw);
            eq(tr.t.capacity(),512);eq(tr.t.rows().size(),256);
            tr.put(keep);eq(tr.t.rows().size(),257);eq(tr.t.listOnly(),false);
            tr.remove(keep);eq(tr.t.rows().size(),256);
            tr.put(keep);eq(tr.t.rows().size(),257);
            tr.cold();eq(tr.t.capacity(),512);eq(tr.t.listOnly(),false);
            tr.remove(keep);eq(tr.t.rows().size(),256);
            tr.cold();drainRoots(tr,tr.t.rows().size());tr.cold();
        }
        if(!emit)System.out.println("native final-capacity banner boundary: "+tr.step+" operations, two exact 256→257→256→257→cold→256 retained tree sequences at 512");
    }
    static ListTag frameTreeRows(int count){
        var rows=treeBoundaryRows(false).elements().subList(0,count);
        return new ListTag(10,List.copyOf(rows));
    }
    private static void frameTreeTrace(boolean emit){
        var tr=new Trace(emit);var raw=frameTreeRows(254);
        var a=new BlockPos(2,64,3);var b=new BlockPos(3,64,3);
        var frame=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{a.x(),a.y(),a.z()}),
                "entity_id",new IntTag(99),"rotation",new IntTag(180)));
        var map=new StockMapScaling.MapData("minecraft:overworld",0,0,1,true,false,true,
                new StockMapScaling.SavedContents(new ByteArrayTag(new byte[16384]),raw,new ListTag(10,List.of(frame)),null));
        for(var row:raw.elements())tr.put((CompoundTag)row);
        eq(tr.t.listOnly(),false);tr.frame(map,a);
        map=map.replaceFrame(a,101,90);tr.frame(map,a);
        map=map.insertFrame(b,102,270);tr.frame(map,b);
        eq(map.insertFrame(new BlockPos(4,64,3),103,90),null);
        var cold=StockMapScaling.MapData.read(map.packedData());tr.coldFrame(cold);
        if(!emit)System.out.println("native independent banner tree and frame index: "+tr.step+" operations, actual cap512 receipt unaffected by frame replacement/growth, exact cold reconstruction");
    }
    private static void rasterTrace(boolean emit){
        var tr=new Trace(emit);
        for(boolean keepTree:List.of(true,false)){
            var f=rasterFixture(keepTree);
            for(var raw:f.raw.elements())tr.put((CompoundTag)raw);
            eq(tr.t,f.before);var checked=new ArrayList<String>();
            for(var p:f.columns)checked.addAll(tr.check(p.x(),p.z()));
            eq(checked,f.checked);eq(tr.t,f.after);
            tr.cold();drainRoots(tr,tr.t.rows().size());tr.cold();
        }
        // The actual unlocked item-use tests' remote colliders and
        // physical clicked anchor: list→tree and tree→tree, followed
        // by native cold re-read. No secondary recipient admission.
        for(int count:List.of(10,11)){
            for(var raw:treeToggleRows(count).elements())tr.put((CompoundTag)raw);
            eq(tr.t.listOnly(),count==10);tr.put(row(KEEP,11,"keep"));eq(tr.t.listOnly(),false);
            tr.cold();drainRoots(tr,tr.t.rows().size());tr.cold();
        }
        if(!emit)System.out.println("native dynamic tree raster: "+tr.step+" operations, same-X/Z deletion sequences, tree retained and untreeified, unlocked actual click prefixes, exact cold and retained nodes");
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
    public static void main(String[] args){
        if(args.length>0&&args[0].equals("--native-raster"))rasterTrace(true);
        else if(args.length>0&&args[0].equals("--native-boundary"))boundaryTrace(true);
        else if(args.length>0&&args[0].equals("--native-frame-tree"))frameTreeTrace(true);
        else{exercise(args.length>0&&args[0].equals("--native-table"));if(args.length==0){rasterTrace(false);boundaryTrace(false);frameTreeTrace(false);}}
    }
}
