package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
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

/** Read-only saved marker life remains correctly separate from the real raster transaction. */
public final class StockMapRasterSavedMarkersOwnerTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";
    private static final byte[] BLANK=new byte[16384];
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private record Fixture(String dimension,int cx,int cz,Tag banners,Tag frames,Tag packedBanners,Tag packedFrames,
                           List<PlayMapPackets.Decoration> live,List<PlayMapPackets.Decoration> cold,
                           double x,double z,byte[] patch) {
        StockMapScaling.MapData source(){return data(dimension,cx,cz,banners,frames);}
        byte[] colors(){byte[] value=BLANK.clone();value[127+126*128]=patch[1];value[126+127*128]=patch[2];return value;}
    }
    private static StockMapScaling.MapData data(String dimension,int cx,int cz,Tag banners,Tag frames){
        return new StockMapScaling.MapData(dimension,cx,cz,4,true,false,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(BLANK),banners,frames,null));
    }
    private static CompoundTag frameRow(int cx,int cz,int x,int z,int entity,int rotation){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{cx+x*16,64,cz+z*16}),
                "entity_id",new IntTag(entity),"rotation",new IntTag(rotation)));
    }
    private static CompoundTag banner(int cx,int cz,int x,int z,String color,String label){
        var data=new LinkedHashMap<String,Tag>();data.put("pos",new IntArrayTag(new int[]{cx+x*16,64,cz+z*16}));
        if(color!=null)data.put("color",new StringTag(color));data.put("name",new StringTag(label));return new CompoundTag(data);
    }
    private static PlayMapPackets.Decoration icon(int type,int x,int z,int rot,String name){
        return new PlayMapPackets.Decoration(type,(byte)(x*2),(byte)(z*2),(byte)rot,
                name==null?Optional.empty():Optional.of(new StringTag(name)));
    }
    private static Fixture fixture(String dimension){
        boolean nether=dimension.equals(NETHER);int cx=nether?-1024:-976,cz=nether?-992:-976;
        var old=frameRow(cx,cz,2,3,90,0);var c=frameRow(cx,cz,4,4,91,180);var a=frameRow(cx,cz,2,3,99,90);
        var frames=new ListTag(10,List.of(old,c,a));var packed=new ListTag(10,nether?List.of(c,a):List.of(a,c));
        var early=banner(cx,cz,5,9,"blue","early");var last=banner(cx,cz,5,9,"orange","last");
        var atFrame=banner(cx,cz,2,3,null,"at frame");
        Tag banners=nether?new ListTag(10,List.of(early,atFrame,last)):null;
        Tag packedBanners=nether?new ListTag(10,List.of(atFrame,last)):null;
        var bannerP=icon(11,5,9,8,"last");var bannerQ=icon(10,2,3,8,"at frame");
        var oldMarker=icon(1,2,3,0,null);var cMarker=icon(1,4,4,8,null);var aMarker=icon(1,2,3,4,null);
        var live=new ArrayList<PlayMapPackets.Decoration>();var cold=new ArrayList<PlayMapPackets.Decoration>();
        if(nether){live.add(bannerP);live.add(bannerQ);cold.add(bannerQ);cold.add(bannerP);}
        live.add(oldMarker);live.add(cMarker);live.add(aMarker);
        if(nether){cold.add(cMarker);cold.add(aMarker);}else{cold.add(aMarker);cold.add(cMarker);}
        return new Fixture(dimension,cx,cz,banners,frames,packedBanners,packed,List.copyOf(live),List.copyOf(cold),
                nether?16:80,nether?48:128,nether?new byte[]{0,41,45,0}:new byte[]{0,9,9,0});
    }
    private static StockPlayInventoryOwner inventory(SavedWorldStart saved,StockMapScaling maps,Path root,int serial,int slot)throws Exception{
        var inv=new PlayerInventory<Stack>();inv.setSlot(slot,0,new Stack(StockItemData.id("minecraft:filled_map"),1,
                List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
        var uuid=new UUID(8101,serial);var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    private static StockLockedMapDelivery.Pose pose(Fixture f,String name,double x,double z){
        return new StockLockedMapDelivery.Pose(name,f.dimension,x,z,0,false,OptionalLong.of(0));
    }
    private static Optional<PlayMapPackets.ColorPatch> packet(List<byte[]> out,List<PlayMapPackets.Decoration> expected,boolean requireMarkers)throws IOException{
        if(out.isEmpty()){eq(requireMarkers,false);return Optional.empty();}
        eq(out.size(),1);var packet=PlayMapPackets.decode(out.removeFirst());
        eq(packet.mapId(),7);eq(packet.locked(),false);
        if(requireMarkers)eq(packet.decorations().isPresent(),true);
        if(packet.decorations().isPresent()){
            // Existing player icons are distinct from saved frame/banner keys.
            var saved=packet.decorations().orElseThrow().stream().filter(m->m.type()==1||m.type()>=10).toList();
            eq(saved,expected);
        }
        return packet.patch();
    }
    private static CompoundTag physicalFrame(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item_frame"),"UUID",LiveItemEntities.uuidTag(new UUID(5302,1)),
                "Pos",new ListTag(6,List.of(new DoubleTag(2.5),new DoubleTag(64.5),new DoubleTag(3.5))),
                "block_pos",new IntArrayTag(new int[]{2,64,3}),"Facing",new ByteTag((byte)4),"Fixed",new ByteTag((byte)1),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(1),
                        "components",new CompoundTag(Map.of("minecraft:map_id",new IntTag(7)))))));
    }
    private static void physical(Path root,Fixture f)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        boolean nether=f.dimension.equals(NETHER);
        if(nether)StockCeilingMapRasterOwnerTest.seedNether(root);else StockEndMapRasterOwnerTest.seedEnd(root);
        var spec=nether?StockCeilingMapRasterOwnerTest.spec(root,f.dimension):StockEndMapRasterOwnerTest.spec(root,f.dimension);
        var over=nether?StockCeilingMapRasterOwnerTest.spec(root,OVER):StockEndMapRasterOwnerTest.spec(root,OVER);
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",f.source().packedData()))))));
        byte[] before=Files.readAllBytes(file),after;
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-markers-raster-rescue"));
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld.MultiDimension(saved,List.of(over,spec))){
            var level=world.level(f.dimension);var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            StockDryMapRaster.Read read=(dim,x,z,scale)->!dim.equals(f.dimension)?Optional.empty():
                    nether?level.stockCeilingMapPixel(x,z,scale):level.stockMapPixel(x,z,scale);
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();
            var aInv=inventory(saved,maps,root,1,0);var bInv=inventory(saved,maps,root,2,9);
            try(var a=maps.carrier(aInv,()->true,()->pose(f,"a",f.x,f.z),read);
                var b=maps.carrier(bInv,()->true,()->pose(f,"b",8000,8000),read)){
                for(int step=1;step<=20;step++){
                    a.tick(group->{aOut.addAll(group);return true;});
                    var aPatch=packet(aOut,f.live,step==1);
                    Optional<PlayMapPackets.ColorPatch> aWant=Optional.empty();
                    if(step==1)aWant=Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK));
                    else if(step==14)aWant=Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,f.patch));
                    eq(aPatch,aWant);
                    if(step>=4){
                        b.tick(group->{bOut.addAll(group);return true;});
                        var bPatch=packet(bOut,f.live,step==4||step==14);
                        Optional<PlayMapPackets.ColorPatch> bWant=Optional.empty();
                        if(step==4)bWant=Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK));
                        else if(step==14)bWant=Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,f.patch));
                        eq(bPatch,bWant);
                    }
                    var source=maps.snapshot(7);
                    eq(source.contents().banners(),step<14?f.banners:f.packedBanners);
                    eq(source.contents().frames(),step<14?f.frames:f.packedFrames);
                    eq(Arrays.equals(source.contents().colors().value(),step<14?BLANK:f.colors()),true);
                    eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                }
                // An actual newly registered map holder sees the
                // latest full raster and still-live raw marker life,
                // not the original cached pre-drawing packet.
                var lateOut=new ArrayList<byte[]>();var lateInv=inventory(saved,maps,root,4,9);
                try(var late=maps.carrier(lateInv,()->true,()->pose(f,"late",8000,8000),read)){
                    late.tick(group->{lateOut.addAll(group);return true;});
                    eq(packet(lateOut,f.live,true),Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,f.colors())));
                }
                // A newly discovered actual physical frame is not
                // part of this drawing profile. Keep the existing
                // observed-physical-map and possible-hand-draw fences.
                var entityStore=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/"+
                        f.dimension.replace(':','/')+"/entities")));
                var center=new ChunkPos(0,0);
                entityStore.initializeIfAbsent(center,List.of(physicalFrame()),1,()->{});
                var raw=entityStore.read(center);var ids=new AtomicInteger(100);
                var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),entityStore,ids::incrementAndGet,()->{throw new AssertionError();});
                maps.bindPhysicalFrames(owner,f.dimension);
                // An actual in-range guard which has not joined the
                // ordinary drawing carrier is still a definite conflict.
                var pendingInv=inventory(saved,maps,root,5,0);
                try(var pending=maps.observeFrameDraw(pendingInv,()->true,()->pose(f,"pending",f.x,f.z))){
                    owner.activate(center);eq(ids.get(),100);
                }
                a.tick(group->{aOut.addAll(group);return true;});b.tick(group->{bOut.addAll(group);return true;});
                eq(aOut.size(),0);eq(bOut.size(),0);owner.unload(center);eq(entityStore.read(center).digest(),raw.digest());
            }
            eq(Set.copyOf(level.fullDemand()),demand);
            saved.rescueTick(20);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),false);
        }
        Files.write(file,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);var maps=saved.stockMapScaling();
            eq(maps.snapshot(7).contents().frames(),f.packedFrames);eq(maps.snapshot(7).contents().banners(),f.packedBanners);
            eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),f.colors()),true);
            var out=new ArrayList<byte[]>();var inv=inventory(saved,maps,root,3,9);
            try(var cold=maps.carrier(inv,()->true,()->pose(f,"cold",8000,8000))){
                cold.tick(group->{out.addAll(group);return true;});
                eq(packet(out,f.cold,true),Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,f.colors())));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var nether=fixture(NETHER);var end=fixture(END);
        eq(nether.source().dryRasterSource(),true);eq(end.source().dryRasterSource(),true);
        eq(data(END,end.cx,end.cz,nether.banners,end.frames).dryRasterSource(),false);
        for(var f:List.of(nether,end)){
            var next=f.source().withDryRaster(f.colors());eq(next.contents().banners(),f.packedBanners);
            eq(next.contents().frames(),f.packedFrames);eq(f.source().validDryRasterReplacement(next),true);
            eq(f.source().validDryRasterReplacement(data(f.dimension,f.cx,f.cz,null,null)),false);
            eq(f.source().validDryRasterReplacement(data(f.dimension,f.cx,f.cz,f.banners,f.frames)),false);
        }
        var root=Files.createTempDirectory("stock-map-raster-saved-markers");
        try{physical(root.resolve("nether"),nether);physical(root.resolve("end"),end);
            System.out.println("Nether ceiling saved banner/frame and End saved frame raster: two holders each, combined dirty pixels + live marker order, packed duplicate indexes / cold marker order, observed physical frame refusal, exact rescue");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
