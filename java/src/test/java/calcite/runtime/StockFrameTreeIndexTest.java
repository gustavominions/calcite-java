package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Exact locked existing-anchor replacement over an actual native
 * independent frame-key tree, without granting tree growth. */
public final class StockFrameTreeIndexTest {
    static final String OVER="minecraft:overworld",END="minecraft:the_end";
    static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(4,64,4),C=new BlockPos(15,240,15);
    static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*37+9);}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static int spread(BlockPos p){
        int h=("frame-"+p.x()+","+p.y()+","+p.z()).hashCode();return h^(h>>>16);
    }
    static BlockPos at(CompoundTag row){
        int[] p=((IntArrayTag)row.children().get("pos")).value();return new BlockPos(p[0],p[1],p[2]);
    }
    static CompoundTag row(BlockPos at,int id,int rotation){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}),
                "entity_id",new IntTag(id),"rotation",new IntTag(rotation)));
    }
    static int entity(CompoundTag row){return ((IntTag)row.children().get("entity_id")).value();}
    private static BlockPos b(){
        for(int y=1;y<255;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x,y,z);
            if(!p.equals(A)&&!p.equals(C)&&(spread(p)&511)==(spread(A)&511))return p;
        }
        throw new AssertionError("no same-bin actual frame");
    }
    private static final BlockPos B=b();
    private static ListTag sourceRows(int count){
        var positions=new ArrayList<BlockPos>(List.of(A,B));var seen=new HashSet<>(positions);
        outer:for(int y=1;y<255;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x,y,z);
            if(p.equals(C)||(spread(p)&511)!=(spread(A)&511)||!seen.add(p))continue;
            positions.add(p);if(positions.size()==12)break outer;
        }
        eq(positions.size(),12);
        if(count>12)outer:for(int y=1;y<255;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x,y,z);if(p.equals(C)||!seen.add(p))continue;
            positions.add(p);if(positions.size()==count)break outer;
        }
        eq(positions.size(),count);
        var all=new ArrayList<Tag>();
        for(int n=0;n<count;n++)all.add(row(positions.get(n),500+n,180));
        var raw=new ListTag(10,List.copyOf(all));
        var index=StockFrameIndex.read(raw);eq(index.listOnly(),false);eq(index.capacity(),count==12?64:512);
        eq(index.get(StockFrameIndex.key(row(A,0,0)))!=null,true);
        eq(index.get(StockFrameIndex.key(row(B,0,0)))!=null,true);
        return raw;
    }
    private static StockMapScaling.MapData data(boolean locked,Tag frames){
        return new StockMapScaling.MapData(OVER,0,0,1,true,false,locked,
                new StockMapScaling.SavedContents(new ByteArrayTag(COLORS),null,frames,null));
    }
    private static String ref(String key){return key==null?"~":key.substring(6);}
    private static final class Trace {
        private int step;
        private final boolean emit;
        private StockFrameIndex index=StockFrameIndex.read(null);
        Trace(boolean emit){this.emit=emit;}
        void put(CompoundTag row){
            index=index.put(row);if(index==null)throw new AssertionError("native frame put refused");
            line("T",at(row));
        }
        void replacement(StockMapScaling.MapData next,BlockPos p){
            var prior=index;
            index=next.contents().frameIndex();eq(index.trees(),prior.trees());
            eq(index.capacity(),prior.capacity());line("T",p);
        }
        void growth(StockMapScaling.MapData next,BlockPos p){
            var prior=index;index=next.contents().frameIndex();
            eq(index.rows().size(),prior.rows().size()+1);
            line("T",p);
        }
        void cold(StockMapScaling.MapData map){
            index=StockFrameIndex.read(index.pack());eq(index,map.contents().frameIndex());
            line("R",null);
        }
        void line(String op,BlockPos at){
            step++;
            if(!emit)return;
            var out=new StringBuilder("step ").append(step).append(' ').append(op).append(' ')
                    .append(at==null?"-":at.x()+","+at.y()+","+at.z()).append(" 0 #F@").append(index.capacity());
            for(var row:index.rows())out.append(' ').append(ref(StockFrameIndex.key(row)));
            for(var tree:index.trees()){
                out.append(" #FT").append(tree.bucket());
                for(var n:tree.nodes())out.append(' ').append(ref(n.key())).append(':').append(ref(n.parent()))
                        .append(':').append(ref(n.left())).append(':').append(ref(n.right())).append(':').append(n.red()?1:0);
            }
            System.out.println(out);
        }
    }
    private static void trace(int count,boolean emit){
        var raw=sourceRows(count);var t=new Trace(emit);var source=data(true,raw);
        for(var r:raw.elements())t.put((CompoundTag)r);eq(t.index,source.contents().frameIndex());
        var first=source.replaceFrame(A,101,90);eq(source.validFrameReplacement(first),true);t.replacement(first,A);
        var second=first.replaceFrame(B,102,270);eq(first.validFrameReplacement(second),true);t.replacement(second,B);
        eq(source.validFrameReplacement(second),false);eq(second.insertFrame(C,103,90)!=null,count==12);
        eq(data(false,raw).replaceableFrameSource(),false);eq(data(false,raw).dryRasterSource(),false);
        var forged=data(true,first.contents().frames());
        eq(forged.contents().frameIndex().equals(first.contents().frameIndex()),false);
        eq(source.validFrameReplacement(forged),false);
        var cold=StockMapScaling.MapData.read(second.packedData());t.cold(cold);
        var replaced=cold.replaceFrame(A,103,90);eq(cold.validFrameReplacement(replaced),true);
        t.replacement(replaced,A);
        var later=replaced.replaceFrame(B,104,270);eq(replaced.validFrameReplacement(later),true);
        t.replacement(later,B);t.cold(StockMapScaling.MapData.read(later.packedData()));
        if(!emit)System.out.println("native frame tree "+count+": "+t.step+" operations at cap"+t.index.capacity()+", two actual replacement keys across two cold generations");
    }
    static CompoundTag physical(BlockPos p,int facing,int serial){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),"UUID",LiveItemEntities.uuidTag(new UUID(1991,serial)),
                "Pos",new ListTag(6,List.of(new DoubleTag(p.x()+.5),new DoubleTag(p.y()+.5),new DoubleTag(p.z()+.5))),
                "block_pos",new IntArrayTag(new int[]{p.x(),p.y(),p.z()}),"Facing",new ByteTag((byte)facing),
                "Fixed",new ByteTag((byte)1),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),
                    "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(7)))))));
    }
    static void seed(Path path,StockMapScaling.MapData source)throws IOException{
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",source.packedData()))))));
    }
    static PlayMapPackets.Decoration icon(CompoundTag row){
        var p=at(row);int rot=((IntTag)row.children().get("rotation")).value()/90*4;
        return new PlayMapPackets.Decoration(1,(byte)p.x(),(byte)p.z(),(byte)rot,Optional.empty());
    }
    static List<PlayMapPackets.Decoration> icons(List<? extends Tag> rows){
        return rows.stream().map(r->icon((CompoundTag)r)).toList();
    }
    static final class Peer implements AutoCloseable{
        final StockLockedMapDelivery.Carrier carrier;
        final ArrayList<byte[]> out=new ArrayList<>();
        Peer(StockMapScaling maps,String name,String dim,double position,StockPlayInventoryOwner inv)throws Exception{
            carrier=maps.carrier(inv,()->true,()->new StockLockedMapDelivery.Pose(name,dim,position,position,0,false,OptionalLong.of(0)));
            carrier.tick(g->{out.addAll(g);return true;});
        }
        Peer(StockMapScaling maps,String name,String dim,double position)throws Exception{
            this(maps,name,dim,position,new StockPlayInventoryOwner(null,0,()->true));
        }
        public void close(){carrier.close();}
    }
    static void exact(Peer p,List<PlayMapPackets.Decoration> rows,boolean first)throws Exception{
        eq(p.out.size(),1);
        var expected=new PlayMapPackets.Update(7,(byte)1,true,Optional.of(rows),
                first?Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,COLORS)):Optional.empty()).encode();
        eq(Arrays.equals(p.out.removeFirst(),expected),true);
    }
    private static void physical(Path root,int count)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var raw=sourceRows(count);var source=data(true,raw);
        var first=source.replaceFrame(A,101,90);var both=first.replaceFrame(B,102,270);
        eq(both.contents().frameIndex().listOnly(),false);eq(both.contents().frameIndex().trees(),source.contents().frameIndex().trees());
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        seed(path,source);byte[] original=Files.readAllBytes(path),after;
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        store.initializeIfAbsent(CENTER,count==12?List.of(physical(A,4,1),physical(B,5,2)):
                List.of(physical(A,4,1),physical(B,5,2),physical(C,4,3)),1,()->{});
        var side=store.read(CENTER);
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        var live=new ArrayList<Tag>(raw.elements());eq(live.removeIf(r->entity((CompoundTag)r)==500),true);live.add(row(A,101,90));
        var firstLive=icons(live);eq(live.removeIf(r->entity((CompoundTag)r)==501),true);live.add(row(B,102,270));
        var nextLive=icons(live);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=saved.stockMapScaling();var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);owner.activate(CENTER);eq(ids.get(),102);
            eq(maps.snapshot(7),source);
            try(var near=new Peer(maps,"near",OVER,4);var far=new Peer(maps,"far",OVER,800);var other=new Peer(maps,"other",END,4)){
                var held=Map.of(CENTER,1L);owner.tick(List.of(),held,0,2);
                exact(near,firstLive,true);exact(far,firstLive,true);eq(other.out.size(),0);
                eq(maps.snapshot(7),both);eq(maps.snapshot(7).frameEntity(C),-1);
                eq(maps.snapshot(7).canReserveFrames(Set.of(),C),count==12);
                eq(Arrays.equals(original,Files.readAllBytes(path)),true);
                for(int t=1;t<=20;t++){
                    owner.tick(List.of(CENTER),held,t,2);
                    if(t==20){exact(near,nextLive,false);exact(far,nextLive,false);}
                    else{eq(near.out.size(),0);eq(far.out.size(),0);}
                    eq(other.out.size(),0);
                }
                eq(maps.snapshot(7),both);
                saved.rescueTick(20);saved.checkpointStockMapFrames();after=Files.readAllBytes(path);
                eq(Arrays.equals(original,after),false);owner.unload(CENTER);
            }
        }
        eq(store.read(CENTER).digest(),side.digest());
        Files.write(path,original);byte[] secondAfter;StockMapScaling.MapData second;
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(path)),true);
            var maps=saved.stockMapScaling();var cold=maps.snapshot(7);
            eq(cold,StockMapScaling.MapData.read(both.packedData()));
            eq(cold.contents().frameIndex(),StockFrameIndex.read(both.contents().frames()));
            eq(cold.frameEntity(C),-1);eq(cold.frameEntity(A),101);eq(cold.frameEntity(B),102);
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(1991,4);
            var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,
                    List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
            files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
            var inventory=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
            try(var p=new Peer(maps,"cold",OVER,800,inventory)){exact(p,icons(((ListTag)cold.contents().frames()).elements()),true);}
            // Re-admit the same two exact physical sidecar anchors
            // after a real cold open, with new runtime identities.
            // The native receipt now starts from the cold tree, not
            // the exact previous live tree. The full map's third
            // anchor remains refused in this generation too.
            var coldFirst=cold.replaceFrame(A,103,90);second=coldFirst.replaceFrame(B,104,270);
            var newLive=new ArrayList<Tag>(((ListTag)cold.contents().frames()).elements());
            eq(newLive.removeIf(r->entity((CompoundTag)r)==101),true);newLive.add(row(A,103,90));
            var expectedFirst=icons(newLive);
            eq(newLive.removeIf(r->entity((CompoundTag)r)==102),true);newLive.add(row(B,104,270));
            var expectedSecond=icons(newLive);
            var ids=new AtomicInteger(102);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);owner.activate(CENTER);eq(ids.get(),104);
            try(var near=new Peer(maps,"cold-near",OVER,4);var far=new Peer(maps,"cold-far",OVER,800);
                var other=new Peer(maps,"cold-other",END,4)){
                var held=Map.of(CENTER,2L);owner.tick(List.of(),held,21,2);
                exact(near,expectedFirst,true);exact(far,expectedFirst,true);eq(other.out.size(),0);
                eq(maps.snapshot(7),second);eq(maps.snapshot(7).frameEntity(C),-1);
                for(int t=22;t<=41;t++){
                    owner.tick(List.of(CENTER),held,t,2);
                    if(t==41){exact(near,expectedSecond,false);exact(far,expectedSecond,false);}
                    else{eq(near.out.size(),0);eq(far.out.size(),0);}
                    eq(other.out.size(),0);
                }
                eq(Arrays.equals(after,Files.readAllBytes(path)),true);
                saved.rescueTick(41);saved.checkpointStockMapFrames();secondAfter=Files.readAllBytes(path);
                eq(Arrays.equals(after,secondAfter),false);owner.unload(CENTER);
            }
        }
        eq(store.read(CENTER).digest(),side.digest());Files.write(path,after);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(secondAfter,Files.readAllBytes(path)),true);
            eq(saved.stockMapScaling().snapshot(7),StockMapScaling.MapData.read(second.packedData()));
        }
    }
    private static BlockPos newAnchor(int firstX,int lastX,int target){
        for(int y=1;y<255;y++)for(int z=0;z<16;z++)for(int x=firstX;x<lastX;x++){
            var p=new BlockPos(x,y,z);
            if(!p.equals(A)&&!p.equals(B)&&!p.equals(C)&&(spread(p)&127)==target)return p;
        }
        throw new AssertionError("no actual growth anchor");
    }
    static final BlockPos G1=newAnchor(0,16,spread(A)&127),G2=newAnchor(16,32,(spread(A)&127)^64);
    private static void colliders(List<BlockPos> positions,Set<BlockPos> seen,int count,int mask,int target){
        int found=0;
        outer:for(int y=1;y<255;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x,y,z);
            if(p.equals(G1)||p.equals(G2)||p.equals(C)||(spread(p)&mask)!=target||!seen.add(p))continue;
            positions.add(p);if(++found==count)break outer;
        }
        eq(found,count);
    }
    static ListTag growthRows(int count,boolean weak){
        var positions=new ArrayList<BlockPos>();var seen=new HashSet<BlockPos>();
        if(count==255)colliders(positions,seen,12,511,spread(A)&511);
        else{
            colliders(positions,seen,weak?6:12,127,spread(A)&127);
            colliders(positions,seen,weak?5:8,127,(spread(A)&127)^64);
        }
        outer:for(int y=1;y<255;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x,y,z);
            if(p.equals(G1)||p.equals(G2)||p.equals(C)||(spread(p)&63)==(spread(A)&63)||!seen.add(p))continue;
            positions.add(p);if(positions.size()==count)break outer;
        }
        eq(positions.size(),count);
        var rows=new ArrayList<Tag>();for(int n=0;n<count;n++)rows.add(row(positions.get(n),700+n,180));
        var raw=new ListTag(10,List.copyOf(rows));var index=StockFrameIndex.read(raw);
        eq(index.listOnly(),false);eq(index.capacity(),count==255?512:64);
        if(weak)eq(index.trees().size(),1);
        return raw;
    }
    private static void growthGuards(){
        // Both native split sides at most six are a fully retained
        // list receipt now, only for the canonical literal locked owner.
        var pending=data(true,growthRows(47,true));
        eq(pending.canReserveFrames(Set.of(),G1),true);
        eq(pending.canReserveFrames(Set.of(G1),G2),true);
        var atThreshold=data(true,growthRows(48,true));
        eq(atThreshold.canReserveFrames(Set.of(),G2),true);
        var next=atThreshold.insertFrame(G2,102,270);eq(next!=null,true);
        eq(next.contents().frameIndex().capacity(),128);eq(next.contents().frameIndex().listOnly(),true);
        eq(next.replaceableFrameSource(),true);
        eq(data(false,next.contents().frames()).replaceableFrameSource(),false);
    }
    private static void weakTrace(){
        var raw=growthRows(48,true);var source=data(true,raw);var tr=new Trace(true);
        for(var r:raw.elements())tr.put((CompoundTag)r);
        eq(source.canReserveFrames(Set.of(G1),G2),true);
        // Actual native insertion untreeifies the previous frame
        // tree, then the already reserved next anchor still belongs
        // to the exact locked receipt owner and can grow its list.
        var first=source.insertFrame(G2,102,270);tr.growth(first,G2);
        eq(tr.index.capacity(),128);eq(tr.index.listOnly(),true);
        var next=first.insertFrame(G1,101,90);tr.growth(next,G1);eq(tr.index.listOnly(),true);
        tr.cold(StockMapScaling.MapData.read(next.packedData()));
    }
    private static void growthTrace(boolean full,boolean emit){
        var raw=growthRows(full?255:47,false);var source=data(true,raw);
        var tr=new Trace(emit);for(var r:raw.elements())tr.put((CompoundTag)r);
        eq(tr.index,source.contents().frameIndex());eq(source.canReserveFrames(Set.of(),G1),true);
        eq(source.canReserveFrames(Set.of(G1),G2),!full);
        StockMapScaling.MapData after;
        if(full){
            after=source.insertFrame(G1,101,90);tr.growth(after,G1);
            eq(after.contents().frameIndex().rows().size(),256);
            eq(after.contents().frameIndex().capacity(),512);
            eq(after.insertFrame(G2,102,270),null);
        }else{
            // The two admitted keys are reserved in G1→G2 order;
            // their actual physical due turns are G2→G1.
            var first=source.insertFrame(G2,102,270);tr.growth(first,G2);
            eq(first.contents().frameIndex().capacity(),64);
            after=first.insertFrame(G1,101,90);tr.growth(after,G1);
            var index=after.contents().frameIndex();eq(index.capacity(),128);
            eq(index.trees().size(),2);eq(index.rows().size(),49);
        }
        tr.cold(StockMapScaling.MapData.read(after.packedData()));
        if(!emit)System.out.println("native frame tree growth "+(full?"255→256":"47→49")+
                ": "+tr.step+" operations, exact due order and final split/cold");
    }
    private static void physicalGrowth(Path root,boolean full)throws Exception{physicalGrowth(root,full,false);}
    private static void physicalGrowth(Path root,boolean full,boolean weak)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var raw=growthRows(full?255:weak?48:47,weak);var source=data(true,raw);
        var first=source.insertFrame(full?G1:G2,full?101:102,full?90:270);
        var afterMap=full?first:first.insertFrame(G1,101,90);
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        seed(path,source);byte[] original=Files.readAllBytes(path),after;
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        var east=new ChunkPos(1,0);
        store.initializeIfAbsent(CENTER,List.of(physical(G1,4,1)),1,()->{});
        store.initializeIfAbsent(east,List.of(physical(G2,5,2)),1,()->{});
        var sideA=store.read(CENTER);var sideB=store.read(east);
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-rescue"));
        class FrameSpace implements LiveItemEntities.World,calcite.game.ExperienceOrb.World{
            public boolean available(ChunkPos p){return p.equals(CENTER)||p.equals(east);}
            public LiveItemEntities.Move move(calcite.game.Vec3 p,calcite.game.Vec3 v){throw new AssertionError();}
            public LiveItemEntities.Fluid fluid(calcite.game.Vec3 p){return LiveItemEntities.Fluid.NONE;}
            public double groundFriction(calcite.game.Vec3 p){return .6;}
            public int minY(){return 0;}
            public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb b){return List.of();}
        }
        var live=new ArrayList<Tag>(raw.elements());live.add(row(full?G1:G2,full?101:102,full?90:270));
        var firstLive=icons(live);if(!full)live.add(row(G1,101,90));var finalLive=icons(live);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=saved.stockMapScaling();var ids=new AtomicInteger(100);var space=new FrameSpace();
            var a=new LiveItemEntities(space,store,ids::incrementAndGet,()->{throw new AssertionError();});
            var b=new LiveItemEntities(space,store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(a,OVER);maps.bindPhysicalFrames(b,OVER);
            a.activate(CENTER);eq(ids.get(),101);
            b.activate(east);eq(ids.get(),full?101:102); // actual shared reservation
            var heldA=Map.of(CENTER,4L);var heldB=Map.of(east,5L);
            var stale=a.prepareResidents(List.of(),heldA);
            eq(a.tickPrepared(stale,List.of(),Map.of(CENTER,6L),0,2),false);
            a.tick(List.of(),heldA,0,2); // no actual packet subscriber yet
            eq(maps.snapshot(7),source);
            saved.checkpointStockMapFrames();eq(Arrays.equals(original,Files.readAllBytes(path)),true);
            try(var near=new Peer(maps,"near",OVER,4);var far=new Peer(maps,"far",OVER,800);
                var other=new Peer(maps,"other",END,4)){
                b.tick(List.of(),heldB,1,2);
                if(full){eq(near.out.size(),0);eq(far.out.size(),0);eq(maps.snapshot(7),source);}
                else{
                    exact(near,firstLive,true);exact(far,firstLive,true);
                    eq(maps.snapshot(7),first);eq(maps.snapshot(7).frameEntity(G1),-1);
                }
                eq(other.out.size(),0);
                for(int t=2;t<=41;t++){
                    a.tick(List.of(CENTER),heldA,t,2);b.tick(List.of(east),heldB,t,2);
                    eq(other.out.size(),0);
                }
                exact(near,finalLive,full);exact(far,finalLive,full);
                eq(maps.snapshot(7),afterMap);eq(maps.snapshot(7).frameEntity(G1),101);
                eq(maps.snapshot(7).frameEntity(G2),full?-1:102);
                eq(maps.snapshot(7).contents().frameIndex().capacity(),full?512:128);
                eq(maps.snapshot(7).contents().frameIndex().rows().size(),full?256:weak?50:49);
                eq(maps.snapshot(7).contents().frameIndex().listOnly(),weak);
                eq(Arrays.equals(original,Files.readAllBytes(path)),true);
                saved.rescueTick(41);saved.checkpointStockMapFrames();after=Files.readAllBytes(path);
                eq(Arrays.equals(original,after),false);a.unload(CENTER);b.unload(east);
            }
        }
        eq(store.read(CENTER).digest(),sideA.digest());eq(store.read(east).digest(),sideB.digest());
        Files.write(path,original);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(path)),true);
            var maps=saved.stockMapScaling();var cold=maps.snapshot(7);
            eq(cold,StockMapScaling.MapData.read(afterMap.packedData()));
            var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(1991,5);
            var inv=new PlayerInventory<Stack>();inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,
                    List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
            files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
            var inventory=new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
            try(var p=new Peer(maps,"cold",OVER,800,inventory)){
                exact(p,icons(((ListTag)cold.contents().frames()).elements()),true);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0){
            if(args[0].equals("growth-split"))growthTrace(false,true);
            else if(args[0].equals("growth-full"))growthTrace(true,true);
            else if(args[0].equals("growth-weak"))weakTrace();
            else trace(Integer.parseInt(args[0]),true);
            return;
        }
        trace(12,false);trace(256,false);growthGuards();growthTrace(false,false);growthTrace(true,false);
        var root=Files.createTempDirectory("stock-native-frame-tree");
        try{
            physical(root.resolve("small"),12);physical(root.resolve("wide"),256);
            physicalGrowth(root.resolve("growth-split"),false);physicalGrowth(root.resolve("growth-full"),true);
            physicalGrowth(root.resolve("growth-weak"),false,true);
            System.out.println("locked physical frame trees: eight actual anchor replacements across two generations at cap64/512; five actual growth anchors in reverse due/shared-cap order, exact native retained/untreeified two-sided splits, unchanged sidecars, twenty-six live and five cold exact packets; no-recipient, stale, unlocked and cap controls, exact map rescue");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
