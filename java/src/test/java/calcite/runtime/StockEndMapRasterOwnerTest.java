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

/** Two independent actual selected-hand draws of one physical End map. */
public final class StockEndMapRasterOwnerTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final int CENTER=-976;
    private static final byte[] BLANK=new byte[16384];
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static StockMapScaling.MapData map(){return new StockMapScaling.MapData(END,CENTER,CENTER,4,true,false,false);}
    private static StockLockedMapDelivery.Pose pose(String name,double x,double z){
        return new StockLockedMapDelivery.Pose(name,END,x,z,0,false,OptionalLong.of(0));
    }
    static void seedEnd(Path root)throws IOException{seedEnd(root,-2,2,-2,2);}
    static void seedEnd(Path root,int minX,int maxX,int minZ,int maxZ)throws IOException{
        var folder=Files.createDirectories(root.resolve("dimensions/minecraft/the_end/region"));
        var reg=VanillaWorldRegistries.v26_4_1();int endStone=reg.blockStates().decode(new StringTag("minecraft:end_stone"));
        var w=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            w.setBlock(x,40,z,endStone);blocks.set(x,40&15,z,endStone);
        }
        var sections=new ArrayList<Tag>();for(int y=-1;y<=16;y++){
            var section=ChunkSectionNbt.create(y).withLight(false,new NibbleLayer(0));
            if(y==(40>>4))section=section.withPalette(blocks.kind(),reg.blockStates(),blocks);sections.add(section.tag());
        }
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(w.heightWords(kind)));
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++){
            var p=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(p,0);
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("sections",new ListTag(10,sections));
            tags.put("Heightmaps",new CompoundTag(heights));tags.put("isLightOn",new ByteTag((byte)1));
            try(var region=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),false)){
                doc.withTag(new CompoundTag(tags)).writeTo(region,AnvilCompression.DEFLATE,1);
            }
        }
    }
    static TicketedStockWorld.Spec spec(Path root,String dim)throws IOException{
        return new TicketedStockWorld.Spec(dim,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                at->{throw new AssertionError("End map requested new terrain "+at);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){}
                },2,2,dim.equals(OVER),1,1,()->false,t->{});
    }
    private static StockPlayInventoryOwner inv(SavedWorldStart saved,StockMapScaling maps,Path root,int serial,int slot)throws Exception{
        var slots=new PlayerInventory<Stack>();
        slots.setSlot(slot,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(7301,serial);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),slots,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    private static Optional<PlayMapPackets.ColorPatch> patch(List<byte[]> packets)throws IOException{
        if(packets.isEmpty())return Optional.empty();eq(packets.size(),1);
        var map=PlayMapPackets.decode(packets.removeFirst());eq(map.mapId(),7);eq(map.locked(),false);return map.patch();
    }
    private static Optional<PlayMapPackets.ColorPatch> full(){
        return Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK));
    }
    private static Optional<PlayMapPackets.ColorPatch> delta(int x,int y,int w,int h,byte...data){
        return Optional.of(new PlayMapPackets.ColorPatch(x,y,w,h,data));
    }
    private static void physical(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);seedEnd(root);
        var dir=Files.createDirectories(root.resolve("data/minecraft/maps"));var file=dir.resolve("7.dat");
        Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",map().packedData()))))));
        byte[] original=Files.readAllBytes(file),after;
        var journal=Files.createDirectory(root.resolveSibling("end-map-rescue"));
        byte[] expected=BLANK.clone();
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld.MultiDimension(saved,List.of(spec(root,OVER),spec(root,END)))){
            eq(saved.realms().stream().anyMatch(r->r.name().equals(END)&&r.type().equals(END)&&!r.ceiling()),true);
            var level=world.level(END);var restored=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)restored.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(restored);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
            eq(level.stockMapPixel(-32,-32,4).orElseThrow(),new WorldChunk.DryMapPixel(2,40,16));
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            StockDryMapRaster.Read read=(dim,x,z,scale)->dim.equals(END)?level.stockMapPixel(x,z,scale):Optional.empty();
            var aInv=inv(saved,maps,root,1,0);var bInv=inv(saved,maps,root,2,9);
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();
            try(var a=maps.carrier(aInv,()->true,()->pose("a",80,128),read);
                var b=maps.carrier(bInv,()->true,()->pose("b",80,112),read)){
                for(int step=1;step<=22;step++){
                    if(step==4){
                        var held=bInv.inventory().slot(9,0);bInv.inventory().setSlot(9,0,null);bInv.inventory().setSlot(0,0,held);
                    }
                    a.tick(group->{aOut.addAll(group);return true;});
                    Optional<PlayMapPackets.ColorPatch> expectA=Optional.empty();
                    if(step==1)expectA=full();
                    else if(step==14)expectA=delta(126,126,2,2,(byte)0,(byte)9,(byte)9,(byte)0);
                    else if(step==16)expectA=delta(124,126,2,2,(byte)0,(byte)9,(byte)9,(byte)0);
                    else if(step==19)expectA=delta(127,127,1,1,(byte)9);
                    eq(patch(aOut),expectA);
                    boolean accept=step!=14; // keep A's dirty rectangle for B
                    b.tick(group->{bOut.addAll(group);return accept;});
                    Optional<PlayMapPackets.ColorPatch> expectB=Optional.empty();
                    if(step==1)expectB=full();
                    else if(step==14)expectB=delta(126,126,2,2,(byte)0,(byte)9,(byte)9,(byte)0);
                    // B's own step 12 updates more pixels; its rejected
                    // A patch and new dirty rectangle union, not stale retry.
                    else if(step==15)expectB=delta(124,126,4,2,(byte)0,(byte)9,(byte)0,(byte)9,
                            (byte)9,(byte)0,(byte)9,(byte)0);
                    else if(step==18)expectB=delta(127,127,1,1,(byte)9);
                    eq(patch(bOut),expectB);
                    if(step==14){expected[126+127*128]=9;expected[127+126*128]=9;}
                    if(step==15){expected[124+127*128]=9;expected[125+126*128]=9;}
                    if(step==18)expected[127+127*128]=9;
                    eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),expected),true);
                    eq(Arrays.equals(original,Files.readAllBytes(file)),true);
                }
            }
            eq(Set.copyOf(level.fullDemand()),demand);
            saved.rescueTick(22);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
            eq(Arrays.equals(original,after),false);
        }
        Files.write(file,original);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);
            eq(Arrays.equals(expected,saved.stockMapScaling().snapshot(7).contents().colors().value()),true);
            eq(saved.stockMapScaling().snapshot(7).dimension(),END);
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-end-map-raster");
        try{physical(root.resolve("end"));System.out.println("End raster: 25 physical FULL end-stone columns, 2 real drawing holders independent steps, 5 changed pixels, rejected patch merges 4x2, per-holder next-turn patches, exact cold rescue");}
        finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
