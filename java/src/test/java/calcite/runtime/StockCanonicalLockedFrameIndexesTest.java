package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockFrameTreeIndexTest.*;

/** Whole bounded canonical literal locked frame index: native early
 * list growth, treeification, dual exact independent tables and the
 * actual combined row/reservation budget. No unlocked or rich gate. */
public final class StockCanonicalLockedFrameIndexesTest {
    private static final ChunkPos EAST=new ChunkPos(1,0),SOUTH=new ChunkPos(0,1);
    private static BlockPos southern(){
        for(int y=1;y<255;y++)for(int z=16;z<32;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x,y,z);
            if((spread(p)&63)==(spread(G1)&63))return p;
        }
        throw new AssertionError("no southern actual frame collision");
    }
    private static final BlockPos G3=southern();
    private static StockMapScaling.MapData map(boolean locked,Tag banners,Tag frames){
        return new StockMapScaling.MapData(OVER,0,0,1,true,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),banners,frames,null));
    }
    private static ListTag earlyRows(){
        var rows=new ArrayList<Tag>();
        outer:for(int y=1;y<255;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x,y,z);
            if(p.equals(G1)||(spread(p)&63)!=(spread(G1)&63))continue;
            rows.add(row(p,800+rows.size(),180));if(rows.size()==8)break outer;
        }
        eq(rows.size(),8);var raw=new ListTag(10,List.copyOf(rows));
        var index=StockFrameIndex.read(raw);eq(index.capacity(),16);eq(index.listOnly(),true);
        return raw;
    }
    private static ListTag mixedRows(){
        return new ListTag(10,List.copyOf(growthRows(47,false).elements().subList(0,14)));
    }
    private static StockMapScaling.MapData source(boolean mixed){
        return map(true,mixed?StockBannerTreeIndexTest.frameTreeRows(240):null,mixed?mixedRows():earlyRows());
    }
    private static String pos(BlockPos p){return p.x()+","+p.y()+","+p.z();}
    private static String ref(String key,int prefix){return key==null?"~":key.substring(prefix);}
    private static final class Trace {
        private final boolean emit;
        private int step;private boolean frameMode;
        private StockBannerIndex banners=StockBannerIndex.read(null);
        private StockFrameIndex frames=StockFrameIndex.read(null);
        Trace(boolean emit){this.emit=emit;}
        void banner(CompoundTag row){banners=banners.put(row);line("+",pos(at(row)));}
        void frame(CompoundTag row){frames=frames.put(row);frameMode=true;line("T",pos(at(row)));}
        void actual(StockMapScaling.MapData after,BlockPos at){
            eq(after.contents().bannerIndex(),banners);frames=after.contents().frameIndex();
            line("T",pos(at));
        }
        void cold(StockMapScaling.MapData after){
            banners=StockBannerIndex.read(banners.pack());frames=StockFrameIndex.read(frames.pack());
            eq(after.contents().bannerIndex(),banners);eq(after.contents().frameIndex(),frames);
            line("R","-");
        }
        void line(String op,String p){
            step++;
            if(!emit)return;
            var out=new StringBuilder("step ").append(step).append(' ').append(op).append(' ').append(p)
                    .append(' ').append(banners.capacity());
            for(var row:banners.rows())out.append(' ').append(ref(StockBannerIndex.key(row),7));
            for(var tree:banners.trees()){
                out.append(" |").append(tree.bucket());nodes(out,tree,7);
            }
            if(frameMode){
                out.append(" #F@").append(frames.capacity());
                for(var row:frames.rows())out.append(' ').append(ref(StockFrameIndex.key(row),6));
                for(var tree:frames.trees()){out.append(" #FT").append(tree.bucket());nodes(out,tree,6);}
            }
            System.out.println(out);
        }
        private static void nodes(StringBuilder out,StockBannerIndex.TreeBin bin,int prefix){
            for(var n:bin.nodes())out.append(' ').append(ref(n.key(),prefix)).append(':').append(ref(n.parent(),prefix))
                    .append(':').append(ref(n.left(),prefix)).append(':').append(ref(n.right(),prefix)).append(':').append(n.red()?1:0);
        }
    }
    private record Steps(StockMapScaling.MapData a,StockMapScaling.MapData b,StockMapScaling.MapData c,BlockPos old){}
    private static Steps steps(StockMapScaling.MapData source,boolean mixed){
        if(!mixed){
            eq(source.canReserveFrames(Set.of(G1,G2),G3),true);
            var a=source.insertFrame(G2,102,270);var b=a.insertFrame(G3,103,90);var c=b.insertFrame(G1,101,90);
            eq(a.contents().frameIndex().capacity(),32);eq(a.contents().frameIndex().listOnly(),true);
            eq(b.contents().frameIndex().capacity(),64);eq(b.contents().frameIndex().listOnly(),true);
            eq(c.contents().frameIndex().capacity(),64);eq(c.contents().frameIndex().listOnly(),false);
            eq(c.contents().frameIndex().rows().size(),11);
            eq(map(false,null,a.contents().frames()).replaceableFrameSource(),false);
            return new Steps(a,b,c,null);
        }
        var frameRaw=(ListTag)source.contents().frames();var old=at((CompoundTag)frameRaw.elements().getFirst());
        eq(source.contents().bannerIndex().listOnly(),false);eq(source.contents().frameIndex().listOnly(),false);
        eq(source.canReserveFrames(Set.of(G1),G2),true);
        eq(source.canReserveFrames(Set.of(G1,G2),G3),false);
        var a=source.insertFrame(G2,103,270);var b=a.replaceFrame(old,101,90);var c=b.insertFrame(G1,102,90);
        eq(c.contents().frameIndex().rows().size(),16);eq(c.contents().frameIndex().listOnly(),false);
        eq(c.contents().bannerIndex(),source.contents().bannerIndex());eq(c.contents().bannerIndex().rows().size(),240);
        eq(c.insertFrame(G3,104,90),null);eq(map(false,source.contents().banners(),source.contents().frames()).replaceableFrameSource(),false);
        // A passive rich label is not a canonical literal index path.
        var rows=new ArrayList<>(((ListTag)source.contents().banners()).elements());
        var fields=new HashMap<>(((CompoundTag)rows.getFirst()).children());
        fields.put("name",new CompoundTag(Map.of("text",new StringTag("rich"),"bold",new ByteTag((byte)1))));
        rows.set(0,new CompoundTag(fields));
        eq(map(true,new ListTag(10,rows),source.contents().frames()).replaceableFrameSource(),false);
        var guest=new StockMapScaling.MapData(OVER,0,0,1,true,false,true,new StockMapScaling.SavedContents(
                new ByteArrayTag(COLORS),source.contents().banners(),source.contents().frames(),new CompoundTag(Map.of())));
        eq(guest.replaceableFrameSource(),false);
        eq(map(true,StockBannerTreeIndexTest.frameTreeRows(241),c.contents().frames()).replaceableFrameSource(),false);
        return new Steps(a,b,c,old);
    }
    private static void trace(boolean mixed,boolean emit){
        var source=source(mixed);var test=new Trace(emit);
        if(mixed)for(var raw:((ListTag)source.contents().banners()).elements())test.banner((CompoundTag)raw);
        for(var raw:((ListTag)source.contents().frames()).elements())test.frame((CompoundTag)raw);
        eq(test.frames,source.contents().frameIndex());eq(test.banners,source.contents().bannerIndex());
        var steps=steps(source,mixed);
        test.actual(steps.a,G2);test.actual(steps.b,mixed?steps.old:G3);test.actual(steps.c,G1);
        test.cold(StockMapScaling.MapData.read(steps.c.packedData()));
        if(!emit)System.out.println("native canonical locked "+(mixed?"dual-tree":"early list→tree")+" index: "+test.step+" operations, exact two-table receipts/cold");
    }
    private static List<PlayMapPackets.Decoration> visible(Tag banners,List<Tag> frames){
        var out=new ArrayList<PlayMapPackets.Decoration>();
        if(banners instanceof ListTag rows)for(var raw:rows.elements()){
            var r=(CompoundTag)raw;var p=at(r);
            out.add(new PlayMapPackets.Decoration(10,(byte)p.x(),(byte)p.z(),(byte)8,Optional.of(r.children().get("name"))));
        }
        out.addAll(icons(frames));return List.copyOf(out);
    }
    private static void physicalWorld(Path root,boolean mixed)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var source=source(mixed);var steps=steps(source,mixed);
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        seed(file,source);byte[] original=Files.readAllBytes(file),after;
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        store.initializeIfAbsent(CENTER,mixed?List.of(physical(steps.old,4,1),physical(G1,4,2)):List.of(physical(G1,4,2)),1,()->{});
        store.initializeIfAbsent(EAST,List.of(physical(G2,5,3)),1,()->{});
        store.initializeIfAbsent(SOUTH,List.of(physical(G3,4,4)),1,()->{});
        var sideA=store.read(CENTER);var sideB=store.read(EAST);var sideC=store.read(SOUTH);
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        class FrameSpace implements LiveItemEntities.World,calcite.game.ExperienceOrb.World{
            public boolean available(ChunkPos p){return p.equals(CENTER)||p.equals(EAST)||p.equals(SOUTH);}
            public LiveItemEntities.Move move(calcite.game.Vec3 p,calcite.game.Vec3 v){throw new AssertionError();}
            public LiveItemEntities.Fluid fluid(calcite.game.Vec3 p){return LiveItemEntities.Fluid.NONE;}
            public double groundFriction(calcite.game.Vec3 p){return .6;}
            public int minY(){return 0;}
            public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb b){return List.of();}
        }
        var live=new ArrayList<Tag>(((ListTag)source.contents().frames()).elements());
        live.add(row(G2,mixed?103:102,270));var first=visible(source.contents().banners(),live);
        if(mixed){
            eq(live.removeIf(r->at((CompoundTag)r).equals(steps.old)),true);
            live.add(row(steps.old,101,90));live.add(row(G1,102,90));
        }else{live.add(row(G3,103,90));live.add(row(G1,101,90));}
        var finalLive=visible(source.contents().banners(),live);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=saved.stockMapScaling();var ids=new AtomicInteger(100);var space=new FrameSpace();
            var a=new LiveItemEntities(space,store,ids::incrementAndGet,()->{throw new AssertionError();});
            var b=new LiveItemEntities(space,store,ids::incrementAndGet,()->{throw new AssertionError();});
            var c=new LiveItemEntities(space,store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(a,OVER);maps.bindPhysicalFrames(b,OVER);maps.bindPhysicalFrames(c,OVER);
            a.activate(CENTER);eq(ids.get(),mixed?102:101);
            b.activate(EAST);eq(ids.get(),mixed?103:102);
            c.activate(SOUTH);eq(ids.get(),103); // exact combined budget or third pending early anchor
            eq(maps.snapshot(7),source);
            try(var near=new Peer(maps,"near",OVER,4);var far=new Peer(maps,"far",OVER,800);
                var other=new Peer(maps,"other",END,4)){
                var heldA=Map.of(CENTER,1L);var heldB=Map.of(EAST,2L);var heldC=Map.of(SOUTH,3L);
                b.tick(List.of(),heldB,0,2);eq(maps.snapshot(7),steps.a);
                exact(near,first,true);exact(far,first,true);eq(other.out.size(),0);
                c.tick(List.of(),heldC,0,2);
                eq(maps.snapshot(7),mixed?steps.a:steps.b);
                a.tick(List.of(),heldA,0,2);eq(maps.snapshot(7),steps.c);
                for(int t=1;t<=20;t++){
                    b.tick(List.of(EAST),heldB,t,2);c.tick(List.of(SOUTH),heldC,t,2);a.tick(List.of(CENTER),heldA,t,2);
                    eq(other.out.size(),0);
                }
                exact(near,finalLive,false);exact(far,finalLive,false);
                eq(maps.snapshot(7),steps.c);
                eq(maps.snapshot(7).frameEntity(G3),mixed?-1:103);
                eq(Arrays.equals(original,Files.readAllBytes(file)),true);
                saved.rescueTick(20);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
                eq(Arrays.equals(original,after),false);
                a.unload(CENTER);b.unload(EAST);c.unload(SOUTH);
            }
        }
        eq(store.read(CENTER).digest(),sideA.digest());eq(store.read(EAST).digest(),sideB.digest());eq(store.read(SOUTH).digest(),sideC.digest());
        Files.write(file,original);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            var maps=saved.stockMapScaling();var cold=maps.snapshot(7);
            eq(cold,StockMapScaling.MapData.read(steps.c.packedData()));
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(5993,5);
            var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,
                    List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
            files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
            var inventory=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
            try(var peer=new Peer(maps,"cold",OVER,800,inventory)){
                exact(peer,visible(cold.contents().banners(),((ListTag)cold.contents().frames()).elements()),true);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0){trace(args[0].equals("mixed"),true);return;}
        trace(false,false);trace(true,false);
        var root=Files.createTempDirectory("stock-locked-canonical-index");
        try{
            physicalWorld(root.resolve("early"),false);physicalWorld(root.resolve("mixed"),true);
            System.out.println("whole bounded locked canonical fixed-frame index: actual 8→9→10→11 early list/tree, and 240 banner +14 frame dual trees with two distinct grows/one replacement to 256; third shared cap denied, exact eight live/two cold packets, six unchanged sidecars and byte-exact rescue");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
