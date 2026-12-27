package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.game.PlayerInventory;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Real stock Nether ceiling raster: global wrapping noise and current FULL holder only. */
public final class StockCeilingMapRasterOwnerTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final int CX=-1024,CZ=-992;
    private static final byte[] BLANK=new byte[16384];
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static StockMapScaling.MapData map(int cx,int cz){return new StockMapScaling.MapData(NETHER,cx,cz,4,true,false,false);}
    private static StockLockedMapDelivery.Pose pose(String name,double x,double z){
        return new StockLockedMapDelivery.Pose(name,NETHER,x,z,0,false,OptionalLong.of(21474836500L));
    }
    private static int nativeColor(int x,int z){
        long initial=(x+(long)z*231871)&0xffffffffL;
        long mixed=(initial*initial*31287121L+initial*11L)&0xffffffffL;
        return (mixed>>>20&1)==0?10:11;
    }
    private static void pure(){
        var w=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        for(int exp=0;exp<=4;exp++)for(int x:new int[]{Integer.MIN_VALUE,-1024,-32,-16,0,16,32,2147483632})
            for(int z:new int[]{Integer.MIN_VALUE,-2048,-32,-16,0,16,32,2147483632}){
                var p=w.stockCeilingMapPixel(x,z,exp).orElseThrow();
                eq(p,new WorldChunk.DryMapPixel(nativeColor(x,z),100,1<<exp));
                eq(p.shaded(0,3,3),(byte)(p.color()*4+2));eq(p.shaded(100,3,3),(byte)(p.color()*4+1));
            }
        eq(w.stockCeilingMapPixel(-31,0,4).isEmpty(),true);
        var reads=new ArrayList<String>();
        var cut=StockDryMapRaster.draw(map(CX,CZ),BLANK,pose("a",16,48),14,(dim,x,z,scale)->{
            eq(dim,NETHER);reads.add(x+","+z);return w.stockCeilingMapPixel(x,z,scale);
        });
        eq(reads,List.of("-32,-32","-32,-16","-32,0","-32,16","-16,-32","-16,-16","-16,0","-16,16"));
        eq(cut.minX(),126);eq(cut.maxX(),127);eq(cut.minY(),126);eq(cut.maxY(),127);
        byte[] expect=BLANK.clone();expect[126+127*128]=45;expect[127+126*128]=41;
        eq(Arrays.equals(cut.colors(),expect),true);
        eq(StockDryMapRaster.draw(map(CX,CZ),BLANK,pose("a",16,48),14,(dim,x,z,s)->
                x==-16&&z==16?Optional.empty():w.stockCeilingMapPixel(x,z,s)),null);
        eq(Arrays.equals(BLANK,new byte[16384]),true);
    }
    private static void seedNether(Path root)throws Exception{
        // The common physical fixture has a custom-named Nether type;
        // make this separate real realm the standard stock Nether.
        var worldGen=root.resolve("data/minecraft/world_gen_settings.dat");
        Named named;try(var stream=Files.newInputStream(worldGen)){named=NbtCodec.readCompressedNamed(stream,NbtCodec.DEFAULT_LIMITS);}
        var top=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)top.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        dimensions.put(NETHER,Objects.requireNonNull(dimensions.remove("fixture:deep")));
        data.put("dimensions",new CompoundTag(dimensions));top.put("data",new CompoundTag(data));
        Files.write(worldGen,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(top)))));
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
        var sections=new ArrayList<Tag>();
        for(int y=-1;y<=16;y++)sections.add(ChunkSectionNbt.create(y).withLight(false,new NibbleLayer(0)).tag());
        var w=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(w.heightWords(kind)));
        for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++){
            var pos=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(pos,0);
            var tags=new LinkedHashMap<>(doc.tag().children());
            tags.put("sections",new ListTag(10,sections));tags.put("Heightmaps",new CompoundTag(heights));tags.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),false)){
                doc.withTag(new CompoundTag(tags)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
        }
    }
    private static TicketedStockWorld.Spec spec(Path root,String dim)throws IOException{
        return new TicketedStockWorld.Spec(dim,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                at->{throw new AssertionError("ceiling sample requested generation "+at);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){}
                },2,2,dim.equals(OVER),1,1,()->false,t->{});
    }
    private static StockPlayInventoryOwner inventory(SavedWorldStart saved,StockMapScaling maps,Path root,int serial,int map,int slot)throws Exception{
        var slots=new PlayerInventory<Stack>();
        slots.setSlot(slot,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(map)))));
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(16201,serial);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),slots,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    private static Optional<PlayMapPackets.ColorPatch> patch(List<byte[]> out,int id)throws IOException{
        if(out.isEmpty())return Optional.empty();eq(out.size(),1);
        var value=PlayMapPackets.decode(out.removeFirst());eq(value.mapId(),id);eq(value.locked(),false);return value.patch();
    }
    private static void saveMap(Path path,StockMapScaling.MapData data)throws IOException{
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data.packedData()))))));
    }
    private static void physical(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);seedNether(root);
        var dir=Files.createDirectories(root.resolve("data/minecraft/maps"));var file=dir.resolve("7.dat");var bad=dir.resolve("8.dat");
        saveMap(file,map(CX,CZ));saveMap(bad,map(10000,10000));
        byte[] before=Files.readAllBytes(file),badBefore=Files.readAllBytes(bad),after;
        byte[] finalColors=BLANK.clone();finalColors[126+127*128]=45;finalColors[127+126*128]=41;
        var journal=Files.createDirectory(root.resolveSibling("ceiling-raster-rescue"));
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld.MultiDimension(saved,List.of(spec(root,OVER),spec(root,NETHER)))){
            eq(saved.realms().stream().anyMatch(r->r.name().equals(NETHER)&&r.type().equals(NETHER)&&r.ceiling()),true);
            var level=world.level(NETHER);eq(level.stockCeilingMapPixel(-32,16,4).isEmpty(),true);
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var at:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,at);
            var demand=Set.copyOf(level.fullDemand());
            // Ceiling samples are independent even of an actual wet surface.
            var value=level.stockCeilingMapPixel(-32,16,4).orElseThrow();
            eq(value,new WorldChunk.DryMapPixel(11,100,16));
            int water=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water"));
            eq(level.lighting().replace(new BlockPos(-32,64,16),water).isPresent(),true);
            eq(level.stockDryMapPixel(-32,16,4).isEmpty(),true);eq(level.stockCeilingMapPixel(-32,16,4).orElseThrow(),value);
            var maps=saved.stockMapScaling();StockDryMapRaster.Read read=(dim,x,z,scale)->dim.equals(NETHER)?level.stockCeilingMapPixel(x,z,scale):Optional.empty();
            var aInv=inventory(saved,maps,root,1,7,0);var bInv=inventory(saved,maps,root,2,7,9);
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();
            try(var a=maps.carrier(aInv,()->true,()->pose("a",16,48),read);
                var b=maps.carrier(bInv,()->true,()->pose("b",5000,5000),read)){
                for(int step=1;step<=16;step++){
                    a.tick(group->{aOut.addAll(group);return true;});
                    b.tick(group->{bOut.addAll(group);return true;});
                    Optional<PlayMapPackets.ColorPatch> expect=Optional.empty();
                    if(step==1)expect=Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK));
                    if(step==14)expect=Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,41,45,0}));
                    eq(patch(aOut,7),expect);eq(patch(bOut,7),expect);
                    eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),step<14?BLANK:finalColors),true);
                    eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                }
            }
            var noChunk=inventory(saved,maps,root,3,8,0);var out=new ArrayList<byte[]>();
            try(var missing=maps.carrier(noChunk,()->true,()->pose("missing",10000,10000),read)){
                missing.tick(group->{out.addAll(group);return true;});
                eq(out.size(),0);eq(Arrays.equals(maps.snapshot(8).contents().colors().value(),BLANK),true);
            }
            eq(Set.copyOf(level.fullDemand()),demand);
            saved.rescueTick(16);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),false);eq(Arrays.equals(badBefore,Files.readAllBytes(bad)),true);
        }
        Files.write(file,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            var data=saved.stockMapScaling().snapshot(7);eq(data.dimension(),NETHER);eq(data.locked(),false);
            eq(Arrays.equals(data.contents().colors().value(),finalColors),true);
        }
    }
    public static void main(String[] args)throws Exception{
        pure();var root=Files.createTempDirectory("stock-ceiling-map-raster");
        try{physical(root.resolve("nether"));System.out.println("Nether ceiling: 320 wrapping global noise samples, exact half-radius 8 reads / 2 pixels, wet terrain ignored, two physical holder patches, absent FULL denied, checkpoint and rescue exact");}
        finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
