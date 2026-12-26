package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class StockStartsPoiOwnerTest {
    private static final String DIM="minecraft:the_nether";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(19,30),
            WITHDRAW=new ChunkPos(-15,-17),TERRAIN=new ChunkPos(-21,47),ORPHAN=new ChunkPos(13,-18),LATE_ORPHAN=new ChunkPos(-73,41);
    public static void main(String[]args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null)StandaloneSkip.missing("stock starts POI assets");
        Path root=Files.createTempDirectory("starts-poi44");
        try{
            SavedWorldStartTest.setUp(root);var settings=netherSettings(root);
            Path region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            Path poi=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/poi"));
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            var ticks=SavedChunkTicks.stockOwner();
            try(var world=SavedWorldStart.open(root)){
                var gen=world.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var storage=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                // Actual saved starts documents, each with a known POI block in the
                // disk terrain and a separate invalid stale sidecar record.
                for(var at:List.of(A,B,WITHDRAW,TERRAIN)){
                    var doc=withPoiBlock(gen.freshLocateStarts(at).orElseThrow());write(region,doc);
                    writePoi(poi,at,invalid(at));
                }
                writePoi(poi,ORPHAN,invalid(ORPHAN));
                byte[] aTerrain=raw(region,A).orElseThrow(),aPoi=raw(poi,A).orElseThrow();
                byte[] withdrawn=raw(poi,WITHDRAW).orElseThrow(),orphan=raw(poi,ORPHAN).orElseThrow();
                // The detached map search uses this exact read-only storage method.
                if(!(storage.readStartsStage(A) instanceof TicketedStockChunks.StartsRead.Loaded)||
                        world.pendingStockPoi(DIM,A).isPresent()||!Arrays.equals(aPoi,raw(poi,A).orElseThrow()))
                    throw new AssertionError("search-only stage read queued or saved a POI repair");
                try(var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    level.requestStructureStarts(A);pool.submit(()->{}).get(20,TimeUnit.SECONDS);
                    // Both actual disk reads and detached repair plan have completed,
                    // but no owning cut, no queued/physical POI and no accepted stage.
                    if(level.structureStarts(A).isPresent()||world.pendingStockPoi(DIM,A).isPresent()||
                            !Arrays.equals(aPoi,raw(poi,A).orElseThrow()))throw new AssertionError("detached worker changed POI");
                    if(!level.pollStructureStarts(A)||level.structureStarts(A).isEmpty()||level.available(A))
                        throw new AssertionError("matching actual proto did not accept");
                    var staged=world.pendingStockPoi(DIM,A).orElseThrow();verify(A,staged);
                    if(!Arrays.equals(aPoi,raw(poi,A).orElseThrow()))throw new AssertionError("POI written before checkpoint");
                    world.checkpointStockPois();
                    if(world.pendingStockPoi(DIM,A).isPresent()||!Arrays.equals(aTerrain,raw(region,A).orElseThrow()))
                        throw new AssertionError("checkpoint affected terrain or left repair");
                    verify(A,(CompoundTag)NbtCodec.readNamed(raw(poi,A).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag());

                    // A newer physical POI after worker completion is not overwritten
                    // and the stage is not accepted against the stale before image.
                    level.requestStructureStarts(B);pool.submit(()->{}).get(20,TimeUnit.SECONDS);
                    var newer=PoiChunkData.writeCurrent(new PoiChunkData.Chunk(0,16,Map.of(0,
                            new PoiChunkData.Section(true,List.of(new PoiChunkData.Record((B.x()<<4)+3,3,(B.z()<<4)+3,"minecraft:home",0))))));
                    writePoi(poi,B,newer);byte[] newerBytes=raw(poi,B).orElseThrow();
                    if(level.pollStructureStarts(B)||level.structureStarts(B).isPresent()||world.pendingStockPoi(DIM,B).isPresent())
                        throw new AssertionError("stale POI accepted");
                    if(!Arrays.equals(newerBytes,raw(poi,B).orElseThrow()))throw new AssertionError("newer POI overwritten");
                    for(int i=0;i<2;i++)level.ageTickets(true);

                    // A newer terrain row invalidates the same detached repair even
                    // if the POI bytes themselves still match.
                    byte[] terrainPoi=raw(poi,TERRAIN).orElseThrow();
                    level.requestStructureStarts(TERRAIN);pool.submit(()->{}).get(20,TimeUnit.SECONDS);
                    var old=ChunkNbtDocument.read(raw(region,TERRAIN).orElseThrow());
                    var fields=new LinkedHashMap<>(old.tag().children());fields.put("InhabitedTime",new LongTag(99));
                    write(region,old.withTag(new CompoundTag(fields)));
                    byte[] newTerrain=raw(region,TERRAIN).orElseThrow();
                    if(level.pollStructureStarts(TERRAIN)||level.structureStarts(TERRAIN).isPresent()||
                            world.pendingStockPoi(DIM,TERRAIN).isPresent()||
                            !Arrays.equals(terrainPoi,raw(poi,TERRAIN).orElseThrow())||
                            !Arrays.equals(newTerrain,raw(region,TERRAIN).orElseThrow()))
                        throw new AssertionError("stale terrain accepted a POI repair");
                    for(int i=0;i<2;i++)level.ageTickets(true);

                    // A completed but never accepted detached repair is withdrawn.
                    level.requestStructureStarts(WITHDRAW);pool.submit(()->{}).get(20,TimeUnit.SECONDS);
                    for(int i=0;i<2;i++)level.ageTickets(true);
                    if(level.structureStarts(WITHDRAW).isPresent()||world.pendingStockPoi(DIM,WITHDRAW).isPresent()||
                            !Arrays.equals(withdrawn,raw(poi,WITHDRAW).orElseThrow()))throw new AssertionError("withdrawn repair leaked");

                    // Fresh absent terrain with an orphan POI needs a different live POI
                    // owner. Refuse, rather than silently accepting without its state.
                    level.requestStructureStarts(ORPHAN);pool.submit(()->{}).get(20,TimeUnit.SECONDS);
                    if(level.pollStructureStarts(ORPHAN)||level.structureStarts(ORPHAN).isPresent()||
                            world.pendingStockPoi(DIM,ORPHAN).isPresent())throw new AssertionError("orphan POI accepted");
                    for(int i=0;i<2;i++)level.ageTickets(true);
                    if(raw(region,ORPHAN).isPresent()||!Arrays.equals(orphan,raw(poi,ORPHAN).orElseThrow()))
                        throw new AssertionError("orphan terrain/POI changed");
                    // A later orphan also wins before a freshly accepted stage parks.
                    level.requestStructureStarts(LATE_ORPHAN);pool.submit(()->{}).get(20,TimeUnit.SECONDS);
                    if(!level.pollStructureStarts(LATE_ORPHAN))throw new AssertionError("fresh empty-POI stage refused");
                    writePoi(poi,LATE_ORPHAN,invalid(LATE_ORPHAN));byte[] late=raw(poi,LATE_ORPHAN).orElseThrow();
                    for(int i=0;i<2;i++)level.ageTickets(true);
                    if(raw(region,LATE_ORPHAN).isPresent()||!Arrays.equals(late,raw(poi,LATE_ORPHAN).orElseThrow()))
                        throw new AssertionError("late orphan overwritten/paired by a parked stage");
                }
                world.checkpointStockPois();
            }
            try(var world=SavedWorldStart.open(root)){
                verify(A,(CompoundTag)NbtCodec.readNamed(raw(poi,A).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag());
                if(raw(region,ORPHAN).isPresent())throw new AssertionError("orphan terrain persisted");
            }
            System.out.println("level44 paired real saved terrain/POI: detached repair withheld, one actual owner acceptance and physical checkpoint/reopen; changed POI/terrain CAS, completed withdrawal and orphan refused");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static ChunkNbtDocument withPoiBlock(ChunkNbtDocument body){
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:air")));
        states.set(1,3,7,reg.decode(new StringTag("minecraft:cartography_table")));
        return body.withSection(body.sections().getFirst().withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,states));
    }
    private static CompoundTag invalid(ChunkPos at){
        return PoiChunkData.writeCurrent(new PoiChunkData.Chunk(0,16,Map.of(0,
                new PoiChunkData.Section(false,List.of(new PoiChunkData.Record((at.x()<<4)+2,3,(at.z()<<4)+7,"minecraft:home",0))))));
    }
    private static void verify(ChunkPos at,CompoundTag doc){
        var section=PoiChunkData.readCurrent(0,16,doc).chunk().sections().get(0);
        var expected=new PoiChunkData.Record((at.x()<<4)+1,3,(at.z()<<4)+7,"minecraft:cartographer",1);
        if(section==null||!section.valid()||!section.records().equals(List.of(expected)))
            throw new AssertionError("wrong repaired actual POI "+section);
    }
    private static void writePoi(Path poi,ChunkPos at,CompoundTag tag)throws IOException{
        try(var file=AnvilRegionFile.open(poi,at.regionX(),at.regionZ(),false)){
            file.write(at,NbtCodec.writeNamed(new Named("",tag)),AnvilCompression.DEFLATE,17);
        }
    }
    private static CompoundTag netherSettings(Path root)throws IOException{
        Path p=root.resolve("data/minecraft/world_gen_settings.dat");CompoundTag meta;
        try(var in=new GZIPInputStream(Files.newInputStream(p))){meta=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();}
        var data=new LinkedHashMap<>(((CompoundTag)meta.children().get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:nether"),
                "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:nether_wastes"))))))));
        data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)1));
        var settings=new CompoundTag(data);var f=new LinkedHashMap<>(meta.children());f.put("data",settings);
        try(var out=new GZIPOutputStream(Files.newOutputStream(p))){out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(f))));}
        return settings;
    }
    private static void write(Path region,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){doc.writeTo(file,AnvilCompression.DEFLATE,17);}
    }
    private static Optional<byte[]> raw(Path region,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return f.read(at);}
        catch(NoSuchFileException absent){return Optional.empty();}
    }
}
