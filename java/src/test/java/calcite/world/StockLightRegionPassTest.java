package calcite.world;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.runtime.TicketedStockChunks;
import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.time.Duration;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** #1811: actual same-region FULL light-only saves use one physical pass. */
public final class StockLightRegionPassTest {
    private static final String DIM="fixture:deep",FOLDER="dimensions/fixture/deep/region";
    private static final ChunkPos SOURCE=new ChunkPos(100,100),EAST=new ChunkPos(101,100),
            SOUTH=new ChunkPos(100,101),CORNER=new ChunkPos(101,101),SIBLING=new ChunkPos(99,99),POI=new ChunkPos(105,105);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=state("stone"),GLOW=state("glowstone");

    private record Result(Map<ChunkPos,byte[]> images,int batches,List<String> ordered,int forces){}
    private enum Mode{DIRECT,LIGHT_ONLY,TERRAIN}

    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("calcite-stock-light-region-pass");
        try{
            Result control=run(Files.createDirectory(root.resolve("direct")),Mode.DIRECT);
            Result light=run(Files.createDirectory(root.resolve("light")),Mode.LIGHT_ONLY);
            Result grouped=run(Files.createDirectory(root.resolve("group")),Mode.TERRAIN);
            for(var actual:List.of(light,grouped)){
                require(control.images.keySet().equals(actual.images.keySet()),"saved holders differ");
                for(var row:control.images.entrySet())
                    require(Arrays.equals(row.getValue(),actual.images.get(row.getKey())),"different physical NBT at "+row.getKey());
                require(control.ordered.equals(actual.ordered),"grouped journal changed record order");
            }
            require(control.batches==4&&light.batches==2&&grouped.batches==1,"expected four/two/one durable frames: "
                    +control.batches+"/"+light.batches+"/"+grouped.batches);
            require(control.forces==12&&light.forces==6&&grouped.forces==3,"unexpected real MCA force counts: "
                    +control.forces+"/"+light.forces+"/"+grouped.forces);
            System.out.println("StockLightRegionPassTest: one ordinary block edit + three exact light slots, 4/2/1 journal batches, 12/6/3 actual MCA forces, exact NBT and untouched sibling");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static Result run(Path root,Mode mode)throws Exception{
        Path world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        Path region=Files.createDirectories(world.resolve(FOLDER));
        var positions=new ArrayList<ChunkPos>();
        try(var file=AnvilRegionFile.open(region,SOURCE.regionX(),SOURCE.regionZ(),true)){
            for(int x=99;x<=101;x++)for(int z=99;z<=101;z++){
                var at=new ChunkPos(x,z);positions.add(at);body(at).writeTo(file,AnvilCompression.DEFLATE,11);
            }
            var poi=body(POI);
            var floor=poi.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
            int table=state("cartography_table");
            require(StockPoiStates.type(table)>=0,"fixture must contain a real POI");
            floor.set(5,2,5,table);
            poi.withSection(poi.section(0).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),floor))
                .writeTo(file,AnvilCompression.DEFLATE,12);
        }
        byte[] sibling=read(region,SIBLING);
        var settings=settings(world);
        Map<ChunkPos,byte[]> images=new LinkedHashMap<>();
        List<String> ordered=new ArrayList<>();
        int batches=0,forces=0;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            if(mode==Mode.TERRAIN){
                var pending=disk.load(POI).orElseThrow().document();
                require(StockPoiUpdates.load(world.resolve("dimensions/fixture/deep/poi"),POI,0,16,pending.sections()).isPresent(),
                        "fixture did not create pending physical POI repair");
                var prior=disk.load(SIBLING).orElseThrow().document();
                require(disk.stageOrdinaryRegion(List.of(new Storage.SaveRequest(POI,pending,time(pending),new AtomicBoolean(true)),
                        new Storage.SaveRequest(SIBLING,prior,time(prior),new AtomicBoolean(true)))).isEmpty(),
                        "region group bypassed pending POI ownership");
                guards(prior);
            }
            Storage storage=mode==Mode.TERRAIN?disk:new Storage(){
                public boolean groupsOrdinaryRegion(){return mode==Mode.LIGHT_ONLY;}
                public boolean groupsOrdinaryLightRegion(){return mode==Mode.LIGHT_ONLY;}
                public boolean saveOrdinaryRegion(List<Storage.SaveRequest> requests)throws IOException{return disk.saveOrdinaryRegion(requests);}
                public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{return disk.load(at);}
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,
                        AtomicBoolean permit){throw new AssertionError("existing body regenerated");}
                public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
                    disk.save(at,before,after,permit);
                }
            };
            var graph=new ChunkDistanceManager();
            for(var p:positions)graph.addTicket(p.pack(),new Ticket(Type.PREGEN,33));
            while(graph.update()){}
            var constructor=TicketedStockChunks.class.getDeclaredConstructor(ChunkDistanceManager.class,Storage.class,
                    TicketedStockChunks.Generate.class,ExecutorService.class,boolean.class,SavedChunkTicks.class,
                    java.util.function.LongSupplier.class,SavedChunkFeed.Dimension.class,java.util.function.Consumer.class,
                    java.util.function.Consumer.class);
            constructor.setAccessible(true);
            TicketedStockChunks.Generate generate=p->{throw new AssertionError("unexpected generation");};
            java.util.function.LongSupplier time=()->77L;
            java.util.function.Consumer<ChunkPos> loaded=p->{};
            java.util.function.Consumer<LiveChunkEditor.Edit> published=e->{};
            try(var chunks=constructor.newInstance(graph,storage,generate,new Immediate(),false,TICKS,time,BOUNDS,loaded,published)){
                var advance=TicketedStockChunks.class.getDeclaredMethod("advance",ChunkPos.class,boolean.class);
                advance.setAccessible(true);
                for(var pos:positions){
                    for(int i=0;i<16&&chunks.ready(pos).isEmpty();i++)advance.invoke(chunks,pos,true);
                    require(chunks.ready(pos).isPresent(),"stock owner did not load "+pos);
                }
                var lighting=(LiveChunkLighting)invoke(chunks,"lighting");
                owner.rescueTick(77);
                var edit=new BlockPos(SOURCE.x()*16+15,8,SOURCE.z()*16+15);
                Path profile=root.resolve("forces.jfr");
                try(var recording=new Recording()){
                    recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();
                    recording.start();
                    require(lighting.editBlock(edit,GLOW)==0,"unexpected initial emitter");
                    invoke(chunks,"collectLighting");
                    invoke(chunks,"flushLighting");
                    recording.stop();recording.dump(profile);
                }
                Path mca=region.resolve(SOURCE.regionFilename()).toAbsolutePath().normalize();
                for(var event:RecordingFile.readAllEvents(profile)){
                    if(event.getEventType().getName().equals("jdk.FileForce")
                            &&Path.of(event.getString("path")).toAbsolutePath().normalize().equals(mca)){
                        require(event.getBoolean("metaData"),"MCA force lost metadata");
                        forces++;
                    }
                }
                for(var pos:positions)images.put(pos,read(region,pos));
                require(Arrays.equals(sibling,images.get(SIBLING)),"unaffected sibling saved differently");
                // Source and all three adjacent columns are physically lit.
                for(var pos:List.of(SOURCE,SOUTH,EAST,CORNER)){
                    var doc=disk.load(pos).orElseThrow().document();
                    var row=doc.section(0).orElseThrow().light(false).orElseThrow();
                    require(row.hasLight(),"lost seam at "+pos);
                }
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                require(journal.problem()==null&&journal.torn()==0,"journal not complete");
                for(var batch:journal.batches()){
                    if(batch.tick()!=77)continue;
                    batches++;
                    for(var row:batch.records()){
                        ordered.add(row.key());
                        var pos=position(row.key());
                        byte[] packed=row.payload();
                        require(Arrays.equals(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(packed,5,packed.length)),
                                images.get(pos)),"journal after-image differs from saved body");
                    }
                }
                require(ordered.equals(List.of(key(SOURCE),key(SOUTH),key(EAST),key(CORNER))),"unexpected ordered edit cut: "+ordered);
            }
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            for(var row:images.entrySet())require(Arrays.equals(row.getValue(),disk.load(row.getKey()).orElseThrow().document().bytes()),
                    "cold owner changed "+row.getKey());
        }
        return new Result(images,batches,ordered,forces);
    }


    private static ChunkNbtDocument time(ChunkNbtDocument doc) {
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("LastUpdate",new LongTag(77));
        return doc.withTag(new CompoundTag(fields));
    }

    private static void guards(ChunkNbtDocument before){
        require(SavedWorldWritePlan.ordinaryLightBody(before,time(before),BOUNDS),"ordinary metadata did not group");
        var section=before.section(0).orElseThrow();
        var lit=before.withSection(section.withLight(false,new NibbleLayer(6)));
        require(SavedWorldWritePlan.ordinaryLightBody(before,lit,BOUNDS),"ordinary light did not group");
        require(!SavedWorldWritePlan.ordinaryLightBody(before,before.withSection(section.withLight(true,new NibbleLayer(6))),BOUNDS),
                "skyless change incorrectly grouped");
        require(!SavedWorldWritePlan.ordinaryLightBody(before,before.withSection(ChunkSectionNbt.create(18)
                .withLight(false,new NibbleLayer(6))),BOUNDS),"out-of-span change incorrectly grouped");
        var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        palette.set(8,8,8,GLOW);
        var ordinary=before.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        require(!SavedWorldWritePlan.ordinaryLightBody(before,ordinary,BOUNDS),"terrain change grouped as light");
        require(SavedWorldWritePlan.ordinaryTerrainBody(before,ordinary,BOUNDS),"ordinary terrain change refused");
        var wrongBiomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),
                REG.biomes().decode(new StringTag("minecraft:forest")));
        require(!SavedWorldWritePlan.ordinaryTerrainBody(before,ordinary.withSection(ordinary.section(0).orElseThrow()
                .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),wrongBiomes)),BOUNDS),"biome rewrite grouped");
        var wrongHeightmaps=new LinkedHashMap<>(ordinary.tag().children());
        wrongHeightmaps.put("Heightmaps",new CompoundTag(Map.of("unknown",new LongArrayTag(new long[]{2}))));
        require(!SavedWorldWritePlan.ordinaryTerrainBody(before,ordinary.withTag(new CompoundTag(wrongHeightmaps)),BOUNDS),
                "unknown heightmap grouped with block edit");
        for(String block:List.of("cartography_table","chest")){
            palette.set(8,8,8,state(block));
            var coupled=before.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
            require(!SavedWorldWritePlan.ordinaryTerrainBody(before,coupled,BOUNDS),"POI/entity ownership crossed grouped save: "+block);
        }
        var fields=new LinkedHashMap<>(before.tag().children());fields.put("fixture",new IntTag(9));
        require(!SavedWorldWritePlan.ordinaryLightBody(before,before.withTag(new CompoundTag(fields)),BOUNDS),"unknown NBT grouped");
        require(!SavedWorldWritePlan.ordinaryTerrainBody(before,before.withTag(new CompoundTag(fields)),BOUNDS),"unknown terrain NBT grouped");
        fields=new LinkedHashMap<>(before.tag().children());
        fields.put("Heightmaps",new CompoundTag(Map.of("MOTION_BLOCKING",new LongArrayTag(new long[]{1}))));
        require(!SavedWorldWritePlan.ordinaryTerrainBody(before,before.withTag(new CompoundTag(fields)),BOUNDS),"heightmap-only rewrite grouped");
    }

    private static ChunkNbtDocument body(ChunkPos pos){
        var doc=ChunkNbtDocument.createFull(pos,0);
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,0,z,STONE);
        var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),ChunkProperties.vanilla26_4_1().plainsBiome());
        doc=doc.withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),floor)
                .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),biomes));
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
        tags.put("fixture",new IntTag(1811));
        return doc.withTag(new CompoundTag(tags));
    }

    private static String key(ChunkPos pos){return FOLDER+"/c."+pos.x()+"."+pos.z()+".chunk";}
    private static ChunkPos position(String key){
        String path=key.substring(key.lastIndexOf('/')+1);var fields=path.split("\\.");
        return new ChunkPos(Integer.parseInt(fields[1]),Integer.parseInt(fields[2]));
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static CompoundTag settings(Path root)throws IOException{
        try(var stream=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            return (CompoundTag)((CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
    }
    private static Object invoke(TicketedStockChunks chunks,String name)throws Exception{
        var m=TicketedStockChunks.class.getDeclaredMethod(name);m.setAccessible(true);
        try{return m.invoke(chunks);}catch(InvocationTargetException e){
            if(e.getCause() instanceof Exception ex)throw ex;
            if(e.getCause() instanceof Error ex)throw ex;
            throw e;
        }
    }
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
