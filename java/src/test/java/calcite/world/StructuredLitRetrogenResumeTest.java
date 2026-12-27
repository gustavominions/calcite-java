package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native lit_as_saved keeps positive structure metadata after old terrain's light step. */
public final class StructuredLitRetrogenResumeTest {
    private static final String DIM="minecraft:overworld";
    private static final long SEED=42;
    private static final ChunkPos CENTER=new ChunkPos(9,11);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final CompoundTag BIOME=new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains")));
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String name,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(name,value);return doc.withTag(new CompoundTag(fields));
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws Exception{
        var at=doc.position();
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,71);}
    }
    private static byte[] read(Path folder,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void clear(Path folder,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){file.clear(at,71);}
    }
    private static void settings(Path root)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        var image=WorldTimeFiles.Image.capture(file);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(prior.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",BIOME)))));
        fields.put("dimensions",new CompoundTag(dims));fields.put("generate_structures",new ByteTag((byte)1));
        fields.put("seed",new LongTag(SEED));WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
    }
    private static ChunkNbtDocument litStage(ChunkNbtDocument full,String stage,String target){
        var flags=new CompoundTag(Map.of("target_status",new StringTag("minecraft:"+target),
                "statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"),new StringTag("minecraft:terrain"),
                        new StringTag("minecraft:features"))),"has_below_zero_retrogen",new ByteTag((byte)1)));
        var maps=new LinkedHashMap<>(((CompoundTag)full.tag().children().get("Heightmaps")).children());
        maps.put("WORLD_SURFACE_WG",maps.get("WORLD_SURFACE"));maps.put("OCEAN_FLOOR_WG",maps.get("OCEAN_FLOOR"));
        return with(with(with(full,"status",new StringTag("minecraft:"+stage)),"retrogen",flags),"Heightmaps",new CompoundTag(maps));
    }
    private static ChunkNbtDocument decoratedStage(ChunkNbtDocument full,FreshStockDecoration.Column body,String status,String target){
        var doc=with(litStage(full,status,target),"isLightOn",new ByteTag((byte)0));
        var sections=new ArrayList<Tag>();
        for(int y=-4;y<20;y++){
            var old=doc.section(y).orElseThrow().withLight(true,null).withLight(false,null);
            var fields=new LinkedHashMap<>(old.tag().children());
            fields.put("noise_biomes",body.terrain().storageSection(y,GeneratedBlockRegistry.stock(),true)
                    .tag().children().get("noise_biomes"));
            sections.add(new CompoundTag(fields));
        }
        return with(doc,"sections",new ListTag(10,sections));
    }
    private static ChunkNbtDocument retainedTerrain(ChunkNbtDocument doc,FreshStockDecoration.Column body){
        var sections=new ArrayList<Tag>();
        for(int y=-4;y<20;y++)sections.add(body.terrain().storageSection(y,GeneratedBlockRegistry.stock(),false).tag());
        return with(doc,"sections",new ListTag(10,sections));
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> drain(TicketedStockChunks.SavedRead.Resume resume){
        while(resume.cohort().advance())check(resume.cohort().nextDecoration()==null,"positive retained light started a feature step");
        check(resume.cohort().lateDecorations().isEmpty(),"positive retained light started a late write");
        return resume.cohort().take().orElseThrow();
    }
    private static TicketedStockChunks.Storage disk(SavedWorldStart owner,StockWorldGeneration gen)throws IOException{
        return owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
    }
    private static TicketedStockChunks.SavedRead.Loaded direct(TicketedStockChunks.Storage disk,StockWorldGeneration gen)throws IOException{
        var read=disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
        if(!(read instanceof TicketedStockChunks.SavedRead.Loaded loaded))throw new AssertionError("lit retrogen started a new generation job");
        return loaded;
    }
    private static void expectRefusal(TicketedStockChunks.Storage disk,StockWorldGeneration gen,String phrase)throws IOException{
        try{direct(disk,gen);throw new AssertionError("bad source admitted: "+phrase);}
        catch(UnsupportedOperationException|IOException refused){check(refused.getMessage().contains(phrase),refused.toString());}
    }
    public static void main(String... args)throws Exception{
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:keys)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var surfaces=SurfaceAssets.open(Path.of(System.getenv(keys[0])));var carvers=CarverAssets.open(Path.of(System.getenv(keys[1])));
        var facts=Path.of(System.getenv(keys[2]));var verified=VerifiedVanillaBundle.open(Path.of(System.getenv(keys[4])));
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(System.getenv(keys[3])),verified),
                JigsawPools.openStock(verified),StockStructureTemplates.open(verified));
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        var world=FreshWorldTerrain.withStructures(DIM,SEED,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
        var proof=world.structureProof(CENTER);
        var starts=(CompoundTag)proof.structures().children().get("starts");
        var refs=(CompoundTag)proof.structures().children().get("References");
        check(proof.adapted()&&starts.children().containsKey("minecraft:village_plains")
                &&refs.children().containsKey("minecraft:village_plains"),"actual seed42 village adapted center");
        var root=Files.createTempDirectory("structured-lit-retrogen");
        try{
            SavedWorldStartTest.setUp(root);settings(root);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            // A real current stock base with the village's exact beardifier and
            // structure data, lit in the real lighting owner. Old terrain may
            // have changed since structure generation; never place it again.
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var p:FeatureDependencyPlan.window(CENTER,1)){
                var made=world.assemble(p);
                cols.put(p,new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures()));
            }
            var full=FreshStockLighting.finish(CENTER,cols,true,TICKS,0).document();
            // This old saved body is settled: unlike a fresh terrain
            // handoff it has no pending post-processing marks.
            full=with(full,"PostProcessing",new ListTag(0,List.of()));
            full=with(with(full,"blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16)))),
                    "fixture:old_structure",new IntTag(3243));
            check(full.tag().children().get("structures").equals(proof.structures()),"actual adapted terrain tag");
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            // All 288 physical immutable FULL slots hold genuine stock starts
            // and references from the same owner. Terrain is a benign complete
            // authored air body; the native lit continuation never reads it.
            for(var at:FeatureDependencyPlan.window(CENTER,8)){
                if(at.equals(CENTER))continue;
                var doc=ChunkNbtDocument.createStructureStarts(at,-4,24,world.savedStructures(at));
                doc=with(with(doc,"status",new StringTag("minecraft:full")),"isLightOn",new ByteTag((byte)1));
                write(folder,doc);halo.put(at,doc.bytes());
            }
            check(halo.size()==288,"complete physical start window");write(folder,full);
            byte[] expectedPacket;
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                expectedPacket=disk.load(CENTER).orElseThrow().packet().encode();
            }
            var lit=litStage(full,"light","full");var anchor=new ChunkPos(CENTER.x()-8,CENTER.z()-8);
            var savedAnchor=ChunkNbtDocument.read(halo.get(anchor));
            check(LegacyProtoCompletion.structuredLitRetrogenSource(lit,BOUNDS)&&!LegacyProtoCompletion.litRetrogen(lit,BOUNDS),
                    "positive source requires actual proof");
            check(!LegacyProtoCompletion.structuredLitRetrogenSource(with(lit,"isLightOn",new ByteTag((byte)0)),BOUNDS)
                    &&!LegacyProtoCompletion.structuredLitRetrogenSource(with(lit,"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))),BOUNDS)
                    &&!LegacyProtoCompletion.structuredLitRetrogenSource(litStage(full,"light","light"),BOUNDS),"unlit, positive mob, reached target not admitted");
            write(folder,lit);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                check(((TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(CENTER,new AtomicBoolean(false),gen,null)).body().isEmpty(),
                        "withdrawn receipt");
                try{
                    disk.readForTicket(CENTER,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator activated");},null);
                    throw new AssertionError("foreign generator admitted");
                }catch(IOException refused){check(refused.getMessage().contains("requires its stock generation owner"),refused.toString());}
                check(Arrays.equals(lit.bytes(),read(folder,CENTER)),"foreign/withdrawn source persisted unchanged");
                clear(folder,anchor);expectRefusal(disk,gen,"complete physical 17x17 slot");
                check(Arrays.equals(lit.bytes(),read(folder,CENTER)),"missing source did not publish");
                write(folder,with(savedAnchor,"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(
                        "minecraft:village_plains",new CompoundTag(Map.of("references",new IntTag(9))))),"References",new CompoundTag(Map.of())))));
                expectRefusal(disk,gen,"saved starts differ from stock proof");
                check(Arrays.equals(lit.bytes(),read(folder,CENTER)),"altered start did not publish");
                write(folder,savedAnchor);
                var alteredRefs=new LinkedHashMap<>(refs.children());
                alteredRefs.put("minecraft:village_plains",new LongArrayTag(new long[]{anchor.pack()}));
                write(folder,with(lit,"structures",new CompoundTag(Map.of("starts",starts,"References",new CompoundTag(alteredRefs)))));
                expectRefusal(disk,gen,"center influence differs from stock proof");
                write(folder,lit);
            }
            for(var stage:List.of(litStage(full,"light","spawn"),lit,litStage(full,"spawn","full"))){
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var got=direct(disk,gen).body().orElseThrow();
                    check(Arrays.equals(got.document().bytes(),full.bytes())&&Arrays.equals(got.packet().encode(),expectedPacket),
                            "actual lit retrogen changed immutable structure, terrain, light or packet");
                    check(Arrays.equals(read(folder,CENTER),full.bytes()),"physical center exact");
                }
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var cold=disk.load(CENTER).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),full.bytes())&&Arrays.equals(cold.packet().encode(),expectedPacket),"cold exact");
                }
                for(var at:halo.keySet())check(Arrays.equals(read(folder,at),halo.get(at)),"neighbor modified: "+at);
            }
            System.out.println("structured lit retrogen: 3 physical/cold FULL and packet pairs, "+full.bytes().length+" / "+
                    expectedPacket.length+" bytes exact, actual village starts/ref and adapted density retained; 288 unchanged FULL slots; 8 refusal controls");
            // Already-decorated positive center: use the actual nine saved
            // terrain bodies from the original independent lighting fixture.
            // FULL neighbors intentionally have no generation-only quart grid.
            for(var entry:cols.entrySet())if(!entry.getKey().equals(CENTER)){
                var at=entry.getKey();var doc=retainedTerrain(ChunkNbtDocument.read(halo.get(at)),entry.getValue());
                write(folder,doc);halo.put(at,doc.bytes());
            }
            var decorated=decoratedStage(full,cols.get(CENTER),"initialize_light","full");
            check(LegacyProtoCompletion.structuredDecoratedRetrogenSource(decorated,-64,24),"positive decorated shape");
            check(!LegacyProtoCompletion.structuredDecoratedRetrogenSource(with(decorated,"status",new StringTag("minecraft:terrain")),-64,24)
                    &&!LegacyProtoCompletion.structuredDecoratedRetrogenSource(with(decorated,"entities",new ListTag(10,List.of(new CompoundTag(Map.of())))),-64,24),
                    "unperformed decoration/positive mobs cannot enter light-only path");
            write(folder,decorated);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                var permitted=new AtomicBoolean(true);
                var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,permitted,gen,null);
                var retained=drain(resume);
                permitted.set(false);check(resume.finish().save(retained).isEmpty(),"withdrawn positive decorated source");
                check(Arrays.equals(read(folder,CENTER),decorated.bytes()),"withdrawal did not publish light");
                resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
                retained=drain(resume);
                write(folder,with(savedAnchor,"fixture:newer",new IntTag(1821)));
                try{resume.finish().save(retained);throw new AssertionError("stale physical start proof published");}
                catch(IOException refused){check(refused.getMessage().contains("physical source changed"),refused.toString());}
                check(Arrays.equals(read(folder,CENTER),decorated.bytes()),"stale proof did not publish light");
                write(folder,savedAnchor);
                var bad=new ChunkPos(CENTER.x()+1,CENTER.z());var badDoc=ChunkNbtDocument.read(halo.get(bad));
                write(folder,with(badDoc,"status",new StringTag("minecraft:terrain")));
                expectRefusal(disk,gen,"complete physical 17x17 slot");write(folder,badDoc);
            }
            for(var stage:List.of(decoratedStage(full,cols.get(CENTER),"features","spawn"),decorated)){
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
                    var retained=drain(resume);
                    check(retained.size()==9&&retained.get(CENTER).structures().equals(proof.structures()),"only nine saved lighting columns");
                    var result=resume.finish().save(retained).orElseThrow();
                    check(Arrays.equals(result.document().bytes(),full.bytes())&&Arrays.equals(result.packet().encode(),expectedPacket),
                            "positive decorated retrogen changed retained terrain/metadata or output light");
                    check(Arrays.equals(read(folder,CENTER),full.bytes()),"positive decorated physical FULL exact");
                }
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var result=disk.load(CENTER).orElseThrow();
                    check(Arrays.equals(result.document().bytes(),full.bytes())&&Arrays.equals(result.packet().encode(),expectedPacket),
                            "positive decorated cold exact");
                }
                for(var at:halo.keySet())check(Arrays.equals(read(folder,at),halo.get(at)),"positive decorated neighbor modified: "+at);
            }
            System.out.println("structured decorated retrogen: 2 retained 9-column light-only physical/cold FULL and packet pairs, "+
                    full.bytes().length+" / "+expectedPacket.length+" bytes exact; 288 unchanged FULL slots; 5 refusal controls");
            System.out.println("ok");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
