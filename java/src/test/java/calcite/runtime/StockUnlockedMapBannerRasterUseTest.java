package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class StockUnlockedMapBannerRasterUseTest {
    private static final String END="minecraft:the_end",OVER="minecraft:overworld";
    private static final int CENTER=-976;
    private static final byte[] BLANK=new byte[16384];
    private static final BlockPos CLICK=new BlockPos(17,39,16),OFF=new BlockPos(8000,39,8000);
    private static final CompoundTag BANNER=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{17,39,16}),
            "color",new StringTag("blue"),"name",new StringTag("keep")));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static StockLockedMapDelivery.Pose pose(String name,AuthoritativeMovement.Snapshot motion){
        var p=motion.position();return new StockLockedMapDelivery.Pose(name,END,p.x(),p.z(),0,false,OptionalLong.of(12345));
    }
    private static final PlayMapPackets.Decoration ICON=new PlayMapPackets.Decoration(21,(byte)124,(byte)124,(byte)8,
            Optional.of(new StringTag("keep")));
    private static ListTag boundaryRows(){
        var index=StockBannerIndex.read(null);var raw=new ArrayList<Tag>();
        outer:for(int y=0;y<256;y++)for(int x=-1000;x<-984;x++)for(int z=-1000;z<-984;z++){
            var row=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{x,y,z}),"name",new StringTag("remote "+raw.size())));
            var next=index.put(row);if(next==null||!next.listOnly())continue;index=next;raw.add(row);
            if(raw.size()==256)break outer;
        }
        eq(raw.size(),256);return new ListTag(10,raw);
    }
    private static List<PlayMapPackets.Decoration> icons(Tag rows){
        var out=new ArrayList<PlayMapPackets.Decoration>();
        if(rows==null)return out;
        for(var raw:((ListTag)rows).elements()){
            var m=((CompoundTag)raw).children();int[] at=((IntArrayTag)m.get("pos")).value();
            if(m.get("color")!=null){out.add(ICON);continue;}
            float x=(float)(at[0]-CENTER)/16F,z=(float)(at[2]-CENTER)/16F;
            out.add(new PlayMapPackets.Decoration(10,(byte)(int)((double)(x*2F)+.5D),
                    (byte)(int)((double)(z*2F)+.5D),(byte)8,Optional.of(m.get("name"))));
        }
        return out;
    }
    private static ListTag addPacked(Tag prior){
        var map=new HashMap<String,Tag>(prior==null?16:512);
        if(prior instanceof ListTag list)for(var raw:list.elements())map.put(StockBannerIndex.key((CompoundTag)raw),raw);
        map.put(StockBannerIndex.key(BANNER),BANNER);return new ListTag(10,List.copyOf(map.values()));
    }
    private static void physical(Path root,boolean tracking,boolean boundary)throws Exception{physical(root,tracking,boundary,0);}
    private static void physical(Path root,boolean tracking,boolean boundary,int treeCount)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        // Only the two native scan columns at the deciding step, each
        // 12 source FULL chunks (including out-of-radius predecessors).
        StockEndMapRasterOwnerTest.seedEnd(root,1,2,-9,2);
        StockRasterBannerCheckOwnerTest.seedBannerChunk(root,false);
        var initialRows=boundary?(treeCount>0?StockBannerTreeIndexTest.treeBoundaryRows(true):boundaryRows()):
                treeCount>0?StockBannerTreeIndexTest.treeToggleRows(treeCount):null;
        var source=new StockMapScaling.MapData(END,CENTER,CENTER,4,tracking,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(BLANK),initialRows,null,null));
        var treeReceipt=treeCount>0?source.contents().bannerIndex().put(BANNER):null;
        if(treeReceipt!=null){
            eq(source.contents().bannerIndex().listOnly(),treeCount==10);eq(treeReceipt.listOnly(),false);
            if(boundary){eq(treeReceipt.capacity(),512);eq(treeReceipt.rows().size(),257);}
        }
        var packed=treeReceipt==null?addPacked(initialRows):(ListTag)treeReceipt.pack();
        var liveIcons=new ArrayList<>(icons(initialRows));liveIcons.add(ICON);
        StockMapBannerUseOwnerTest.seedMap(root,7,source);var file=root.resolve("data/minecraft/maps/7.dat");
        byte[] before=Files.readAllBytes(file),after;var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-unlocked-banner-raster-rescue"));
        byte[] expected=BLANK.clone();
        for(int y=119;y<=127;y++)expected[126+y*128]=9;
        for(int y=118;y<=127;y++)if(y!=119)expected[127+y*128]=9;
        var patch=new byte[20];for(int i=0;i<10;i++){if(i!=1)patch[i*2+1]=9;if(i!=0)patch[i*2]=9;}
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var levels=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){
            var level=levels.level(END);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=1;x<=2;x++)for(int z=-9;z<=2;z++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),
                    new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());eq(demand.size(),24);
            var maps=saved.stockMapScaling();var actor=StockMapBannerUseOwnerTest.inv(saved,maps,root,1);
            var recipient=StockMapBannerUseOwnerTest.inv(saved,maps,root,2);
            var bStack=recipient.inventory().slot(0,0);recipient.inventory().setSlot(0,0,null);recipient.inventory().setSlot(9,0,bStack);
            var stats=new PlayerStatistics(true);actor.bindStatistics(stats);
            var snapshot=new AtomicReference<>(StockMapBannerUseOwnerTest.motion(CLICK,Mode.SURVIVAL,true));
            var world=new LivePlayWorld(level,false,e->{throw new AssertionError("map use edited terrain");});
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,false,false);
            var reg=VanillaWorldRegistries.v26_4_1();
            var blocks=new LiveBlockUpdates(world,key->reg.blockStates().decode(new StringTag(key)),fluids,512);
            var input=new LiveBlockUseIngress(world,blocks,actor,snapshot::get,()->false,0,256,
                    p->true,p->false,box->true,h->{},null,false,MovementShapeCatalog.builtin(),new UUID(1003,1));
            input.withPlayerEntity(1);input.withMapBannerUse(maps,END,levels::authoritativeGameTime);
            var reads=new ArrayList<String>();var banners=new ArrayList<String>();
            StockDryMapRaster.Read read=new StockDryMapRaster.Read(){
                public boolean bannerChecks(){return true;}
                public Optional<WorldChunk.DryMapPixel> pixel(String dim,int x,int z,int scale){
                    eq(dim,END);reads.add(x+","+z);return level.stockMapPixel(x,z,scale);
                }
                public StockDryMapRaster.BannerMatch banner(String dim,StockDryMapRaster.Banner banner){
                    eq(dim,END);var r=level.stockMapBanner(banner);banners.add(banner.key()+":"+r);return r;
                }
            };
            java.util.function.Supplier<StockLockedMapDelivery.Pose> aPose=()->pose("a",snapshot.get());
            var off=StockMapBannerUseOwnerTest.motion(OFF,Mode.SURVIVAL,true);
            var near=StockMapBannerUseOwnerTest.motion(CLICK,Mode.SURVIVAL,true);
            var bPose=pose("b",off);
            int seq=1;
            try(var a=maps.carrier(actor,()->true,aPose,read);
                var b=maps.carrier(recipient,()->true,()->bPose,read);
                var gb=maps.observeFrameDraw(recipient,()->true,()->bPose)){
                // Registered carrier but no existing holding yet.
                StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                eq(maps.snapshot(7),source);eq(stats.value("minecraft:used","minecraft:filled_map"),0);
                // The native off-raster turn advances step/cadence but
                // performs no chunk access. Step46 selects img126;
                // decor tick45 also sends the marker on that same turn.
                snapshot.set(off);
                for(int step=1;step<=45;step++){a.tick(g->true);b.tick(g->true);}
                eq(reads.size(),0);eq(banners.size(),0);
                snapshot.set(near);
                // Existing holding without matching actual guard.
                StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                eq(maps.snapshot(7),source);
                try(var ga=maps.observeFrameDraw(actor,()->true,aPose)){
                    var competitor=StockMapBannerUseOwnerTest.inv(saved,maps,root,3);
                    try(var pending=maps.observeFrameDraw(competitor,()->true,()->pose("pending",near))){
                        // A different actual unresolved hand draw fences
                        // the whole shared map, not just this carrier.
                        StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                        eq(maps.snapshot(7),source);
                    }
                    try(var pending=maps.observeFrameDraw(competitor,()->true,()->pose("pending",near));
                        var pixelOnly=maps.carrier(competitor,()->true,()->pose("pending",near),
                                (d,x,z,scale)->level.stockMapPixel(x,z,scale))){
                        // A registered potential drawer with a matching
                        // guard still lacks the exact banner capability.
                        StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                        eq(maps.snapshot(7),source);
                    }
                    try(var mismatched=maps.observeFrameDraw(actor,()->true,()->pose("other",near))){
                        StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                        eq(maps.snapshot(7),source);
                    }
                    eq(stats.value("minecraft:used","minecraft:filled_map"),0);eq(reads.size(),0);eq(banners.size(),0);
                    StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                    eq(stats.value("minecraft:used","minecraft:filled_map"),1);
                    eq(maps.snapshot(7).contents().banners(),packed);
                    if(treeReceipt!=null)eq(maps.snapshot(7).contents().bannerIndex(),treeReceipt);
                    if(boundary)eq(maps.snapshot(7).literalBoundarySource(),true);
                    eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),BLANK),true);
                    var aa=new ArrayList<byte[]>();var bb=new ArrayList<byte[]>();
                    a.tick(g->{aa.addAll(g);return true;});b.tick(g->{bb.addAll(g);return true;});
                    eq(aa.size(),1);eq(bb.size(),1);
                    for(var out:List.of(aa.getFirst(),bb.getFirst())){
                        var p=PlayMapPackets.decode(out);eq(p.locked(),false);eq(p.mapId(),7);
                        if(!p.patch().equals(Optional.of(new PlayMapPackets.ColorPatch(126,118,2,10,patch))))throw new AssertionError(Arrays.toString(p.patch().orElseThrow().colors())+" expected "+Arrays.toString(patch));
                        if(tracking)eq(p.decorations().orElseThrow().stream().filter(m->m.type()>=10).toList(),liveIcons);
                        else eq(p.decorations(),Optional.empty());
                    }
                    if(!tracking){
                        // Native nontracking still starts dirty, but
                        // clipped player turns do not remove icons or
                        // increment a clean decoration cadence. The
                        // combined dirty cut sends its pixel rectangle
                        // first; step50 sends the retained marker.
                        snapshot.set(off);aa.clear();bb.clear();
                        for(int step=47;step<=50;step++){
                            a.tick(g->{aa.addAll(g);return true;});b.tick(g->{bb.addAll(g);return true;});
                            if(step<50){eq(aa.size(),0);eq(bb.size(),0);}
                        }
                        eq(aa.size(),1);eq(bb.size(),1);
                        for(var out:List.of(aa.getFirst(),bb.getFirst())){
                            var p=PlayMapPackets.decode(out);eq(p.patch(),Optional.empty());
                            eq(p.decorations().orElseThrow(),liveIcons);
                        }
                    }
                    eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),expected),true);
                    eq(maps.snapshot(7).contents().banners(),packed);
                    if(treeReceipt!=null)eq(maps.snapshot(7).contents().bannerIndex(),treeReceipt);
                    var coords=new ArrayList<String>();
                    for(int x=16;x<=32;x+=16)for(int z=-144;z<=32;z+=16)coords.add(x+","+z);
                    eq(reads,coords);eq(banners,List.of("banner-17,39,16:SAME","banner-17,39,16:SAME"));
                    if(boundary&&treeReceipt!=null){
                        // The exact already registered actor and its
                        // active matching guard continue to own the
                        // map after its first combined raster turn.
                        var other=new BlockPos(18,39,16);
                        snapshot.set(StockMapBannerUseOwnerTest.motion(other,Mode.SURVIVAL,true));
                        StockMapBannerUseOwnerTest.use(input,other,seq++,0,true);
                        eq(stats.value("minecraft:used","minecraft:filled_map"),1);
                        eq(maps.snapshot(7).contents().bannerIndex(),treeReceipt); // 258 refused
                        snapshot.set(near);StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                        treeReceipt=treeReceipt.remove(Set.of(StockBannerIndex.key(BANNER)));
                        eq(maps.snapshot(7).contents().bannerIndex(),treeReceipt);
                        eq(maps.snapshot(7).literalBoundarySource(),false);
                        eq(treeReceipt.rows().size(),256);
                        StockMapBannerUseOwnerTest.use(input,CLICK,seq++,0,true);
                        treeReceipt=treeReceipt.put(BANNER);packed=(ListTag)treeReceipt.pack();
                        eq(maps.snapshot(7).contents().bannerIndex(),treeReceipt);
                        eq(maps.snapshot(7).literalBoundarySource(),true);
                        eq(treeReceipt.rows().size(),257);
                        eq(stats.value("minecraft:used","minecraft:filled_map"),3);
                        eq(reads,coords);eq(banners,List.of("banner-17,39,16:SAME","banner-17,39,16:SAME",
                                "banner-17,39,16:SAME","banner-17,39,16:SAME"));
                    }
                    eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                    eq(Set.copyOf(level.fullDemand()),demand);
                }
            }
            saved.rescueTick(46);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),false);
        }
        Files.write(file,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);var maps=saved.stockMapScaling();
            eq(maps.snapshot(7).contents().banners(),packed);
            if(treeReceipt!=null)eq(maps.snapshot(7).contents().bannerIndex(),StockBannerIndex.read(packed));
            eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),expected),true);
            var inv=StockMapBannerUseOwnerTest.inv(saved,maps,root,4);
            var cold=pose("cold",StockMapBannerUseOwnerTest.motion(OFF,Mode.SURVIVAL,true));
            try(var c=maps.carrier(inv,()->true,()->cold)){
                var out=new ArrayList<byte[]>();c.tick(g->{out.addAll(g);return true;});
                eq(out.size(),1);var p=PlayMapPackets.decode(out.getFirst());
                eq(p.patch(),Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,expected)));
                eq(p.decorations().orElseThrow().stream().filter(m->m.type()>=10).toList(),icons(packed));
            }
        }
    }
    private static void bounded(){
        var nontracking=new StockMapScaling.MapData(END,CENTER,CENTER,4,false,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(BLANK),new ListTag(10,List.of(BANNER)),null,null));
        eq(nontracking.dryRasterSource(),true);
        var frame=new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{17,39,16}),
                "rotation",new IntTag(90),"entity_id",new IntTag(14)));
        var framed=new StockMapScaling.MapData(END,CENTER,CENTER,4,false,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(BLANK),new ListTag(10,List.of(BANNER)),new ListTag(10,List.of(frame)),null));
        eq(framed.dryRasterSource(),false);eq(framed.literalBannerToggleSource(),false);
    }
    public static void main(String[] args)throws Exception{
        bounded();var root=Files.createTempDirectory("stock-unlocked-banner-raster-use");
        try{
            physical(root.resolve("tracked"),true,false);physical(root.resolve("untracked"),false,false);
            physical(root.resolve("boundary"),false,true);
            physical(root.resolve("tree-growth"),true,false,10);
            physical(root.resolve("tree-existing"),false,false,11);
            physical(root.resolve("tree-boundary"),false,true,256);
            System.out.println("unlocked tracked/untracked actual item banner/raster: matched registered holder+guard, 30 competing/absent receipt refusals, 144 existing FULL samples, 108 changed pixels, including native 257th list/tree boundary and exact native list→tree/tree→tree receipts, exact tracking combined/nontracking separate marker cadence for twelve holders, exact cold rescue");
        }
        finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
