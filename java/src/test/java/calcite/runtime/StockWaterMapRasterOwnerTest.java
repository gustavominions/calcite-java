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

/** Native fluid depth/legacy color and water shading over exact existing held stock facts. */
public final class StockWaterMapRasterOwnerTest {
    private static final String OVER="minecraft:overworld";
    private static final int CX=-976,CZ=-992;
    private static final byte[] BLANK=new byte[16384];
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static int state(String id){return REG.blockStates().decode(new StringTag("minecraft:"+id));}
    private static int state(String id,Map<String,String> props){
        var box=new LinkedHashMap<String,Tag>();props.forEach((k,v)->box.put(k,new StringTag(v)));
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(box))));
    }
    private static void fluid(WorldChunk w,int x,int z,int top,int depth,int state){
        for(int i=0;i<depth;i++)w.setBlock(x,top-i,z,state);
    }
    private static void pure(StockFluidFacts facts){
        int water=state("water"),lava=state("lava");
        int top=state("oak_slab",Map.of("type","top","waterlogged","true"));
        int bottom=state("oak_slab",Map.of("type","bottom","waterlogged","true"));
        eq(facts.sturdy(top,1),true);eq(facts.sturdy(bottom,1),false);
        var stock=ChunkProperties.vanilla26_4_1();
        for(int state=0;state<stock.stateCount();state++){
            int f=facts.fluid(state);
            if(f<0||f>2||(f!=0)!=stock.fluid(state))throw new AssertionError("fluid fact mismatch at "+state);
        }
        var w=new WorldChunk(-64,24,stock);
        fluid(w,0,0,10,4,water);fluid(w,0,1,12,8,water);fluid(w,1,0,8,3,lava);
        w.setBlock(1,9,1,top);w.setBlock(1,8,1,water);
        eq(w.stockDryMapPixel(0,0,1).isEmpty(),true);
        eq(w.stockMapPixel(0,0,1,facts).orElseThrow(),new WorldChunk.DryMapPixel(12,9.75,2,4));
        eq(w.stockMapPixel(1,1,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(13,9,1,2));
        w.setBlock(1,9,1,bottom);
        eq(w.stockMapPixel(1,1,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(12,9,1,2));
        eq(w.stockMapPixel(1,0,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(4,8,1,3));
        for(int level=0;level<16;level++){
            w.setBlock(2,10,2,state("water",Map.of("level",Integer.toString(level))));
            eq(w.stockMapPixel(2,2,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(12,10,1,1));
            w.setBlock(2,10,2,state("lava",Map.of("level",Integer.toString(level))));
            eq(w.stockMapPixel(2,2,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(4,10,1,1));
        }
        fluid(w,3,3,-62,3,water);
        // Native decrements solid before its >minY test.
        eq(w.stockMapPixel(3,3,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(12,-62,1,1));
        fluid(w,4,4,-64,1,water);
        eq(w.stockMapPixel(4,4,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(12,-64,1,0));
        w.setBlock(5,8,5,water);w.setBlock(5,7,5,lava);w.setBlock(5,6,5,water);
        eq(w.stockMapPixel(5,5,0,facts).orElseThrow(),new WorldChunk.DryMapPixel(12,8,1,3));
        var shallow=new WorldChunk.DryMapPixel(12,3,16,2);
        var five=new WorldChunk.DryMapPixel(12,3,16,5);
        var seven=new WorldChunk.DryMapPixel(12,3,16,7);
        eq(shallow.shaded(100,126,127),(byte)50);eq(five.shaded(100,126,126),(byte)49);
        eq(seven.shaded(100,126,126),(byte)49);eq(seven.shaded(100,126,127),(byte)48); // native f64 .7+.2 > .9
    }
    private static void wetChunk(Path root,ChunkPos pos,int depth)throws IOException{
        var world=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        int water=state("water");
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)for(int y=0;y<depth;y++){
            world.setBlock(x,y,z,water);blocks.set(x,y,z,water);
        }
        var sections=new ArrayList<Tag>();for(int y=-5;y<=20;y++){
            var section=ChunkSectionNbt.create(y).withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0));
            if(y==0)section=section.withPalette(blocks.kind(),REG.blockStates(),blocks);
            sections.add(section.tag());
        }
        var heights=new LinkedHashMap<String,Tag>();for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,
                WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
        var doc=ChunkNbtDocument.createFull(pos,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("sections",new ListTag(10,sections));fields.put("Heightmaps",new CompoundTag(heights));fields.put("isLightOn",new ByteTag((byte)1));
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),false)){
            doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
        }
    }
    private static StockPlayInventoryOwner inventory(SavedWorldStart saved,StockMapScaling maps,Path root,int serial,int slot)throws Exception{
        var slots=new PlayerInventory<Stack>();slots.setSlot(slot,0,new Stack(StockItemData.id("minecraft:filled_map"),1,
                List.of(new Change(Component.MAP_ID,new NumberValue(7)))));
        var uuid=new UUID(7121,serial);var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),slots,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    private static StockLockedMapDelivery.Pose pose(String name,double x,double z){
        return new StockLockedMapDelivery.Pose(name,OVER,x,z,0,false,OptionalLong.of(0));
    }
    private static Optional<PlayMapPackets.ColorPatch> patch(List<byte[]> out)throws IOException{
        if(out.isEmpty())return Optional.empty();eq(out.size(),1);
        var map=PlayMapPackets.decode(out.removeFirst());eq(map.mapId(),7);eq(map.locked(),false);return map.patch();
    }
    private static void physical(Path root,StockFluidFacts facts)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
        wetChunk(root,new ChunkPos(1,1),7);wetChunk(root,new ChunkPos(2,0),2);
        var path=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        var source=new StockMapScaling.MapData(OVER,CX,CZ,4,true,false,false);
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",source.packedData()))))));
        byte[] before=Files.readAllBytes(path),after;
        byte[] expected=BLANK.clone();expected[126+127*128]=48;expected[127+126*128]=50;
        var journal=Files.createDirectory(root.resolveSibling("water-raster-rescue"));
        var spec=new TicketedStockWorld.Spec(OVER,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                at->{throw new AssertionError("map requested new terrain "+at);},
                owner->{
                    // The same existing exact facts supplied by production LiveSimulationHooks.
                    owner.level().bindMapFluidFacts(facts);
                    return new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){}
                    };
                },2,2,true,1,1,()->false,t->{});
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);var world=new TicketedStockWorld(saved,spec)){
            var level=world.level();var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);for(var at:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,at);
            var demand=Set.copyOf(level.fullDemand());
            eq(level.stockDryMapPixel(16,16,4).isEmpty(),true);
            eq(level.stockMapPixel(16,16,4).orElseThrow(),new WorldChunk.DryMapPixel(12,6,16,7));
            eq(level.stockMapPixel(32,0,4).orElseThrow(),new WorldChunk.DryMapPixel(12,1,16,2));
            var maps=saved.stockMapScaling();
            StockDryMapRaster.Read read=(d,x,z,s)->d.equals(OVER)?level.stockMapPixel(x,z,s):Optional.empty();
            var aOut=new ArrayList<byte[]>();var bOut=new ArrayList<byte[]>();
            try(var a=maps.carrier(inventory(saved,maps,root,1,0),()->true,()->pose("a",80,112),read);
                var b=maps.carrier(inventory(saved,maps,root,2,9),()->true,()->pose("b",8000,8000),read)){
                for(int step=1;step<=16;step++){
                    a.tick(group->{aOut.addAll(group);return true;});b.tick(group->{bOut.addAll(group);return true;});
                    Optional<PlayMapPackets.ColorPatch> exact=Optional.empty();
                    if(step==1)exact=Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK));
                    else if(step==14)exact=Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,50,48,0}));
                    eq(patch(aOut),exact);eq(patch(bOut),exact);
                    eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),step<14?BLANK:expected),true);
                    eq(Arrays.equals(before,Files.readAllBytes(path)),true);
                }
            }
            eq(Set.copyOf(level.fullDemand()),demand);saved.rescueTick(16);saved.checkpointStockMapFrames();after=Files.readAllBytes(path);
            eq(Arrays.equals(before,after),false);
        }
        Files.write(path,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(path)),true);
            eq(Arrays.equals(saved.stockMapScaling().snapshot(7).contents().colors().value(),expected),true);
        }
    }
    public static void main(String[] args)throws Exception{
        String input=args.length>0?args[0]:System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(input==null){calcite.test.StandaloneSkip.missing("pinned stock feature facts");return;}
        var facts=StockFluidFacts.open(Path.of(input));pure(facts);
        var root=Files.createTempDirectory("stock-water-map-raster");
        try{physical(root.resolve("positive"),facts);System.out.println("water raster: 37840 stock fluid flags, 32 liquid levels, sturdy/nonsturdy waterlogging, mixed integer depth + minY edge, exact native water brightness, physical 2-pixel patch to 2 holders, cold rescue");}
        finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
