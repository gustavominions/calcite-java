package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import java.util.concurrent.*;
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
    // Independent native chunk_nbt raw-order witness (see java/docs/evidence/native-retrogen-section-order.json).
    private static ChunkNbtDocument nativeOrderedFullSections(ChunkNbtDocument doc){
        var sections=new ArrayList<Tag>();
        for(var section:doc.sections()){
            var remaining=new LinkedHashMap<>(section.tag().children());
            var ordered=new LinkedHashMap<String,Tag>();
            check(!remaining.containsKey("noise_biomes"),"FULL retained a noise palette");
            for(String key:List.of("block_states","SkyLight","biomes","BlockLight","Y")){
                var tag=remaining.remove(key);if(tag!=null)ordered.put(key,tag);
            }
            ordered.putAll(remaining);sections.add(new CompoundTag(ordered));
        }
        var out=with(doc,"sections",new ListTag(10,sections));
        check(out.tag().equals(doc.tag()),"native ordering changed independent source content");
        return out;
    }
    private static ChunkNbtDocument without(ChunkNbtDocument doc,String key){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.remove(key);return doc.withTag(new CompoundTag(fields));
    }
    private static CompoundTag withStartReferenceTag(CompoundTag structures,String key,Tag count){
        var fields=new LinkedHashMap<>(structures.children());
        var starts=new LinkedHashMap<>(((CompoundTag)fields.get("starts")).children());
        var data=new LinkedHashMap<>(((CompoundTag)starts.get(key)).children());
        data.put("references",count);starts.put(key,new CompoundTag(data));fields.put("starts",new CompoundTag(starts));
        return new CompoundTag(fields);
    }
    private static CompoundTag withStartCount(CompoundTag structures,String key,int count){
        return withStartReferenceTag(structures,key,new IntTag(count));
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
    private static void settings(Path root)throws Exception{settings(root,SEED);}
    private static void settings(Path root,long seed)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        var image=WorldTimeFiles.Image.capture(file);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(prior.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",BIOME)))));
        fields.put("dimensions",new CompoundTag(dims));fields.put("generate_structures",new ByteTag((byte)1));
        fields.put("seed",new LongTag(seed));WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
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
    private static final CompoundTag EMPTY_STRUCTURE=new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),
            "References",new CompoundTag(Map.of())));
    private static ChunkNbtDocument oldGapSource(ChunkPos at,boolean old,String biome,CompoundTag structures){
        var doc=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("structures",structures);fields.put("isLightOn",new ByteTag((byte)(old?0:1)));
        if(old){
            fields.put("status",new StringTag("minecraft:noise_biomes"));
            fields.put("retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:full"),
                    "statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"),new StringTag("minecraft:terrain"),
                            new StringTag("minecraft:features"))),"has_below_zero_retrogen",new ByteTag((byte)1))));
            fields.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
            fields.put("fixture:old_gap",new IntTag(3243));
        }
        var reg=VanillaWorldRegistries.v26_4_1();
        int biomeId=reg.biomes().decode(new StringTag(biome));
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),biomeId);
        var blocksBiome=new RuntimePalette(RuntimePalette.Kind.BIOMES,reg.biomes().size(),biomeId);
        var sections=new ArrayList<Tag>();
        int stone=SurfaceAssets.state("minecraft:stone"),deep=SurfaceAssets.state("minecraft:deepslate");
        for(int y=-4;y<20;y++){
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),
                    old?(y<0?deep:y<4?stone:0):SurfaceAssets.state("minecraft:bedrock"));
            if(old&&y==4)for(int j=0;j<7;j++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                blocks.set(x,j,z,SurfaceAssets.state(j==6?"minecraft:grass_block":j>=3?"minecraft:dirt":"minecraft:stone"));
            var section=ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes(),quart)
                    .withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),blocksBiome);
            sections.add(section.tag());
        }
        fields.put("sections",new ListTag(10,sections));return doc.withTag(new CompoundTag(fields));
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> drainGap(ChunkPos at,TicketedStockChunks.SavedRead.Resume resume){
        int feature=0;
        for(;;){
            var next=resume.cohort().nextDecoration();
            if(next!=null){check(next.equals(at),"positive old terrain tried a neighboring feature");feature++;}
            if(!resume.cohort().advance())break;
        }
        check(feature==1,"exact single center feature pass");
        check(resume.cohort().lateDecorations().isEmpty(),"unexpected late write");
        return resume.cohort().take().orElseThrow();
    }
    private static void parkedTerrainGap(Path root,Path folder,ChunkPos at,FreshWorldTerrain.StructureProof proof,
                    SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
                    ClimateBiomeSource source,FreshWorldTerrain world)throws Exception{
        var old=with(oldGapSource(at,true,"minecraft:plains",proof.structures()),"status",new StringTag("minecraft:terrain"));
        var reg=VanillaWorldRegistries.v26_4_1();var rows=new ArrayList<Tag>();
        int gold=SurfaceAssets.state("minecraft:gold_block"),voidBiome=reg.biomes().decode(new StringTag("minecraft:the_void"));
        for(var section:old.sections()){
            if(section.y()!=-3){rows.add(section.tag());continue;}
            var blocks=section.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).orElseThrow();
            var quarts=section.palette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes()).orElseThrow();
            var blockBiomes=section.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).orElseThrow();
            blocks.set(8,12,8,gold);quarts.set(2,1,2,voidBiome);blockBiomes.set(8,4,8,voidBiome);
            rows.add(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes(),quarts)
                    .withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),blockBiomes).tag());
        }
        old=with(old,"sections",new ListTag(10,rows));
        var post=new ArrayList<Tag>();
        for(int y=-4;y<20;y++)post.add(y==-3?new ListTag(2,List.of(new ShortTag((short)(2<<8|4<<4|3))))
                :new ListTag(0,List.of()));
        old=with(old,"PostProcessing",new ListTag(9,post));
        var blockTick=new calcite.game.ScheduledBlockTicks.Saved(SurfaceAssets.state("minecraft:deepslate"),
                new calcite.game.BlockPos((at.x()<<4)+1,-29,(at.z()<<4)+3),0,1);
        var fluidTick=new calcite.game.ScheduledBlockTicks.Saved(1,new calcite.game.BlockPos((at.x()<<4)+2,-27,(at.z()<<4)+4),0,2);
        var tags=new LinkedHashMap<>(old.tag().children());
        tags.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(blockTick),List.of(fluidTick))).children());
        old=old.withTag(new CompoundTag(tags));
        var terrain=SavedChunkFeed.decodeStockForLighting(with(old,"status",new StringTag("minecraft:full")),BOUNDS).world();
        terrain.primeHeightmaps(EnumSet.allOf(WorldChunk.Heightmap.class));
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:WorldChunk.Heightmap.values())heights.put(kind.name(),new LongArrayTag(terrain.heightWords(kind)));
        old=with(old,"Heightmaps",new CompoundTag(heights));
        check(LegacyProtoCompletion.structuredGapTerrainSource(old,-64,24)&&!LegacyProtoCompletion.structuredGapPreTerrainSource(old,-64,24),
                "positive parked TERRAIN shape");
        check(!LegacyProtoCompletion.structuredGapTerrainSource(with(old,"Heightmaps",new CompoundTag(Map.of())),-64,24),
                "missing WG heightmaps refused");
        var halo=new LinkedHashMap<ChunkPos,byte[]>();var controls=new ArrayList<ChunkNbtDocument>();
        for(var p:FeatureDependencyPlan.window(at,8)){
            var structures=world.savedStructures(p);
            if(p.equals(CENTER))structures=withStartCount(structures,"minecraft:village_plains",7);
            var doc=p.equals(at)?old:oldGapSource(p,false,"minecraft:plains",structures);
            write(folder,doc);if(!p.equals(at))halo.put(p,doc.bytes());controls.add(with(doc,"structures",EMPTY_STRUCTURE));
        }
        byte[] fullBytes,packet;
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
            var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
            var columns=drainGap(at,resume);
            var retained=columns.get(at).terrain().noiseBiomes();var sourceQuarts=SavedTerrainColumns.quarts(old,LEVEL);
            check(retained.size()==24,"all parked quart containers retained");
            for(int i=0;i<24;i++){
                var have=RuntimePalette.unpack(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),retained.get(i));
                for(int n=0;n<64;n++)check(have.get(n)==sourceQuarts.get(i).get(n),"parked quart changed");
            }
            for(var section:old.sections()){
                var savedBiomes=section.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).orElseThrow();
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    check(columns.get(at).terrain().column().biome(x,section.y()*16+y,z)==savedBiomes.get(x,y,z),"parked upscaled biome changed");
            }
            check(columns.get(at).terrain().column().block(8,-36,8)==gold,"old below-zero terrain marker regenerated");
            var originalTicks=SavedChunkTicks.WORLDGEN.read(at,old.tag());
            check(columns.get(at).ticks().blocks().containsAll(originalTicks.blocks())&&columns.get(at).ticks().fluids().containsAll(originalTicks.fluids())
                    &&columns.get(at).terrain().postProcessing().get(1).contains(2<<8|4<<4|3),"parked ticks or post mark lost");
            var result=resume.finish().save(columns).orElseThrow();
            var control=controls.stream().filter(d->d.position().equals(at)).findFirst().orElseThrow();
            var independent=FreshStockDecoration.open(at,DIM,SEED,LEVEL,source,surfaces,carvers,facts,null,false,controls);
            while(independent.advance()){}
            var expected=LegacyProtoCompletion.merge(control,FreshStockLighting.finish(at,independent.take().orElseThrow(),true,TICKS,0),BOUNDS);
            expected=nativeOrderedFullSections(with(expected,"structures",proof.structures()));
            fullBytes=expected.bytes();packet=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
            check(Arrays.equals(result.document().bytes(),fullBytes)&&Arrays.equals(result.packet().encode(),packet)
                    &&Arrays.equals(read(folder,at),fullBytes),"parked positive TERRAIN wrong saved output");
            var oldBlocks=SavedTerrainColumns.blocks(old,LEVEL);var newBlocks=SavedTerrainColumns.blocks(result.document(),LEVEL);
            for(int i=64*256;i<oldBlocks.length;i++)check(oldBlocks[i]==newBlocks[i],"parked old y>=0 changed");
            check(result.ticks().blocks().contains(blockTick)&&result.ticks().fluids().contains(fluidTick)
                    &&SavedPostProcessing.hasMarks(result.document()),"physical parked ticks/mark lost");
        }
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
            var cold=disk.load(at).orElseThrow();
            check(Arrays.equals(cold.document().bytes(),fullBytes)&&Arrays.equals(cold.packet().encode(),packet),"parked positive TERRAIN cold mismatch");
        }
        for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"parked positive TERRAIN wrote neighbor");
        System.out.println("parked positive village TERRAIN: "+fullBytes.length+" NBT / "+packet.length+
                " packet bytes, 1536 retained quarts / 98304 upscaled biome cells, gold marker, two ticks, post mark, one feature step, 288 physical FULL inputs unchanged");
    }

    private static void gap(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
                            ClimateBiomeSource source,FreshWorldTerrain world)throws Exception{
        var at=new ChunkPos(6,7);var proof=world.structureProof(at);
        var crossing=new ChunkPos(4,8);var crossingProof=world.structureProof(crossing);
        check(proof.adapted()&&world.noPlacementVillageGap(at)&&!world.noPlacementVillageGap(crossing)
                &&crossingProof.adapted()&&((CompoundTag)crossingProof.structures().children().get("starts")).children().isEmpty(),
                "actual positive reference-only village gap and intersecting control");
        var root=Files.createTempDirectory("structured-gap-retrogen");
        try{
            SavedWorldStartTest.setUp(root);settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            for(String biome:List.of("minecraft:plains","minecraft:the_void")){
                var halo=new LinkedHashMap<ChunkPos,byte[]>();var controls=new ArrayList<ChunkNbtDocument>();
                var original=oldGapSource(at,true,biome,proof.structures());
                check(LegacyProtoCompletion.structuredGapPreTerrainSource(original,-64,24),"positive old terrain shape");
                for(var p:FeatureDependencyPlan.window(at,8)){
                    var structures=world.savedStructures(p);
                    if(p.equals(CENTER))structures=withStartCount(structures,"minecraft:village_plains",1);
                    var doc=p.equals(at)?original:oldGapSource(p,false,biome,structures);write(folder,doc);
                    if(!p.equals(at))halo.put(p,doc.bytes());controls.add(with(doc,"structures",EMPTY_STRUCTURE));
                }
                byte[] fullBytes,packet;
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    if(biome.equals("minecraft:plains")){
                        check(((TicketedStockChunks.SavedRead.Loaded)disk.readForTicket(at,new AtomicBoolean(false),gen,null)).body().isEmpty(),
                                "withdrawn positive gap");
                        try{disk.readForTicket(at,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator activated");},null);
                            throw new AssertionError("foreign generator admitted positive gap");
                        }catch(IOException refused){check(refused.getMessage().contains("requires its stock generation owner"),refused.toString());}
                        var outer=new ChunkPos(at.x()-8,at.z()-8);var old=ChunkNbtDocument.read(halo.get(outer));
                        clear(folder,outer);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("missing gap proof admitted");}
                        catch(UnsupportedOperationException refused){check(refused.getMessage().contains("complete physical 17x17 slot"),refused.toString());}
                        write(folder,old);
                        var altered=new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),"References",
                                new CompoundTag(Map.of("minecraft:village_plains",new LongArrayTag(new long[]{outer.pack()})))));
                        write(folder,with(original,"structures",altered));
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("wrong gap ref admitted");}
                        catch(UnsupportedOperationException refused){check(refused.getMessage().contains("center influence differs from stock proof"),refused.toString());}
                        write(folder,original);
                        var stale=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                        var body=drainGap(at,stale);write(folder,with(old,"fixture:newer",new IntTag(1821)));
                        try{stale.finish().save(body);throw new AssertionError("stale gap proof published");}
                        catch(IOException refused){check(refused.getMessage().contains("physical source changed"),refused.toString());}
                        write(folder,old);
                        check(Arrays.equals(read(folder,at),original.bytes()),"positive gap refusal controls preserved source");
                    }
                    var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                    var result=resume.finish().save(drainGap(at,resume)).orElseThrow();
                    var control=controls.stream().filter(d->d.position().equals(at)).findFirst().orElseThrow();
                    // Independent ordinary old-terrain owner with no structures. The
                    // distant actual village adapter is above the below-zero work;
                    // it must not change the completed old-range result.
                    var independent=FreshStockDecoration.strictLegacyBorder(at,DIM,SEED,LEVEL,source,surfaces,carvers,facts,controls);
                    while(independent.advance()){}
                    var expected=LegacyProtoCompletion.merge(control,FreshStockLighting.finish(at,independent.take().orElseThrow(),true,TICKS,0),BOUNDS);
                    expected=nativeOrderedFullSections(with(expected,"structures",proof.structures()));
                    fullBytes=expected.bytes();packet=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
                    check(Arrays.equals(result.document().bytes(),fullBytes)&&Arrays.equals(read(folder,at),fullBytes)
                                    &&Arrays.equals(result.packet().encode(),packet),
                            "actual village gap lost retained structures or differed in old terrain/light");
                    var oldBlocks=SavedTerrainColumns.blocks(original,LEVEL);var freshBlocks=SavedTerrainColumns.blocks(result.document(),LEVEL);
                    int changed=0;
                    for(int i=0;i<oldBlocks.length;i++)if(oldBlocks[i]!=freshBlocks[i]){
                        check(i<64*256,"old y>=0 changed");changed++;
                    }
                    check(changed>0&&result.document().tag().children().get("structures").equals(proof.structures()),"old source exact starts/refs and real terrain");
                    System.out.println("positive village gap "+biome+": "+fullBytes.length+" NBT / "+packet.length+
                            " packet bytes, "+changed+" changed below-zero cells, 288 physical FULL inputs unchanged");
                }
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var cold=disk.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),fullBytes)&&Arrays.equals(cold.packet().encode(),packet),"positive old village gap cold exact");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"positive old terrain wrote neighbor");
            }
            parkedTerrainGap(root,folder,at,proof,surfaces,carvers,facts,assets,source,world);
            // Same actual village structure data but a center with an
            // intersecting native jigsaw piece must not use the gap owner.
            var crossed=oldGapSource(crossing,true,"minecraft:plains",crossingProof.structures());
            check(LegacyProtoCompletion.structuredGapPreTerrainSource(crossed,-64,24),"intersecting reference source shape");
            for(var p:FeatureDependencyPlan.window(crossing,8))write(folder,p.equals(crossing)?crossed:
                    oldGapSource(p,false,"minecraft:plains",world.savedStructures(p)));
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                try{disk.readForTicket(crossing,new AtomicBoolean(true),gen,null);throw new AssertionError("intersecting village admitted");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("would require piece placement"),refused.toString());}
                check(Arrays.equals(read(folder,crossing),crossed.bytes()),"intersecting source preserved");
            }
            System.out.println("structured village gap: 3 physical/cold FULL+packet pairs, 6 refusal controls, no neighboring write");
            System.out.println("ok");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    private static void emptyRetainedStarts(SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    StockWorldGeneration.Structures assets,ClimateBiomeSource source,FreshWorldTerrain world)throws Exception{
        var root=Files.createTempDirectory("retained-empty-start-window");
        try{
            SavedWorldStartTest.setUp(root);settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            // Actual stock candidates: wholly above-zero village start, and
            // trial chamber with a piece extent crossing y=0 (not wholly below).
            var trial=new ChunkPos(17,7);
            for(var at:List.of(CENTER,trial)){
                var nativeFresh=world.structureProof(at);
                var freshStarts=(CompoundTag)nativeFresh.structures().children().get("starts");
                check(!freshStarts.children().isEmpty()&&!LegacyProtoCompletion.emptyStructures(nativeFresh.structures()),
                        "actual fresh start predicted");
                var filtered=world.emptyRetainedRetrogenProof(at).orElseThrow();
                check(LegacyProtoCompletion.emptyStructures(filtered.structures())&&!filtered.adapted(),"actual retained-empty index cut");
                var original=oldGapSource(at,true,"minecraft:plains",EMPTY_STRUCTURE);
                var halo=new LinkedHashMap<ChunkPos,byte[]>();var controls=new ArrayList<ChunkNbtDocument>();
                for(var p:FeatureDependencyPlan.window(at,8)){
                    var doc=p.equals(at)?original:oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
                    write(folder,doc);controls.add(doc);if(!p.equals(at))halo.put(p,doc.bytes());
                }
                byte[] fullBytes,packet;
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    if(at.equals(CENTER)){
                        try{gen.resume(at,disk.neighbors(at));throw new AssertionError("direct generic resume bypassed start proof");}
                        catch(IOException refused){check(refused.getMessage().contains("requires its physical start proof"),refused.toString());}
                        var boundary=new ChunkPos(at.x()-8,at.z()-8);var explicit=ChunkNbtDocument.read(halo.get(boundary));
                        var ambiguous=with(explicit,"structures",new CompoundTag(Map.of()));write(folder,ambiguous);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unknown saved starts admitted");}
                        catch(UnsupportedOperationException refused){check(refused.getMessage().contains("without explicit old start receipt"),refused.toString());}
                        write(folder,explicit);
                        var pending=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                        var body=drainGap(at,pending);
                        write(folder,with(explicit,"fixture:newer",new IntTag(1821)));
                        try{pending.finish().save(body);throw new AssertionError("stale empty start window published");}
                        catch(IOException refused){check(refused.getMessage().contains("neighborhood changed"),refused.toString());}
                        check(Arrays.equals(read(folder,at),original.bytes()),"empty-start refusal did not publish");
                        write(folder,explicit);
                    }
                    var pending=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                    var result=pending.finish().save(drainGap(at,pending)).orElseThrow();
                    var independent=FreshStockDecoration.strictLegacyBorder(at,DIM,SEED,LEVEL,source,surfaces,carvers,facts,controls);
                    while(independent.advance()){}
                    var expected=LegacyProtoCompletion.merge(original,FreshStockLighting.finish(at,independent.take().orElseThrow(),true,TICKS,0),BOUNDS);
                    fullBytes=expected.bytes();packet=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
                    check(Arrays.equals(result.document().bytes(),fullBytes)&&Arrays.equals(result.packet().encode(),packet)
                            &&Arrays.equals(read(folder,at),fullBytes)&&result.document().tag().children().get("structures").equals(EMPTY_STRUCTURE),
                            "native retained-empty cut generated or changed structure state");
                }
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var cold=disk.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),fullBytes)&&Arrays.equals(cold.packet().encode(),packet),"cold empty retained starts");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"empty retained start window changed FULL slot");
                System.out.println("retained empty native starts "+at+" omits "+freshStarts.children().keySet()+": "+
                        fullBytes.length+" FULL / "+packet.length+" packet bytes exact; 288 physical FULL slots unchanged");
            }
            var mine=new ChunkPos(0,-17);var start=(CompoundTag)world.savedStarts(mine).children().get("minecraft:mineshaft");
            check(start!=null&&world.emptyRetainedRetrogenProof(mine).isEmpty(),"actual entirely below-zero mineshaft must be added by native");
            var pieces=(ListTag)start.children().get("Children");int low=300,high=-100;
            for(var row:pieces.elements()){
                var bb=((IntArrayTag)((CompoundTag)row).children().get("BB")).value();
                low=Math.min(low,bb[1]);high=Math.max(high,bb[4]);
            }
            check(low>=-64&&high<=-1&&!pieces.elements().isEmpty(),"exact actual full below-zero start extent");
            var original=oldGapSource(mine,true,"minecraft:plains",EMPTY_STRUCTURE);
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var p:FeatureDependencyPlan.window(mine,8)){
                var doc=p.equals(mine)?original:oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
                write(folder,doc);if(!p.equals(mine))halo.put(p,doc.bytes());
            }
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                try{disk.readForTicket(mine,new AtomicBoolean(true),gen,null);throw new AssertionError("native new below-zero start silently erased");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("native below-zero start requires placement"),refused.toString());}
                check(Arrays.equals(read(folder,mine),original.bytes()),"below-zero source was written");
            }
            for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"below-zero refusal changed FULL slot");
            System.out.println("native new wholly-below-zero mineshaft refused, "+pieces.elements().size()+" pieces, Y "+low+".."+high+
                    "; direct bypass/explicit maps/stale proof controls; two actual retained-empty promotions");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    private static void retainedJigsaw(SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    StockWorldGeneration.Structures assets,ClimateBiomeSource source,FreshWorldTerrain oldWorld,ChunkPos at,String id)throws Exception{
        long currentSeed=43;
        var oldStart=oldWorld.savedStarts(at).children().get(id);
        check(oldStart instanceof CompoundTag,"actual old stock jigsaw start");
        var root=Files.createTempDirectory("retained-saved-jigsaw");
        try{
            SavedWorldStartTest.setUp(root);settings(root);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var p:FeatureDependencyPlan.window(at,1)){
                var made=oldWorld.assemble(p);
                cols.put(p,new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures()));
            }
            var full=FreshStockLighting.finish(at,cols,true,TICKS,0).document();
            full=with(with(full,"PostProcessing",new ListTag(0,List.of())),
                    "blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
            // Old world retains this actual own saved jigsaw, not newly
            // predicted starts. Other slots have explicit empty old starts.
            full=with(full,"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(id,oldStart)),
                    "References",new CompoundTag(Map.of(id,new LongArrayTag(new long[]{at.pack()}))))));
            SavedTemplateGeometry geom;
            try(var owner=SavedWorldStart.open(root)){
                geom=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));
                full=SavedTemplateStarts.reload(full,geom,OptionalLong.of(SEED));
            }
            var oldStructures=(CompoundTag)full.tag().children().get("structures");
            var savedStarts=(CompoundTag)oldStructures.children().get("starts");
            var saved=(CompoundTag)savedStarts.children().get(id);
            var stockFacts=FeatureFacts.open(facts);
            check(SavedTemplateStarts.exactStockJigsawStart(id,at,saved,geom,assets.templates(),stockFacts).isPresent(),
                    "actual stock loader reconstructs old jigsaw exactly");
            var fresh=FreshWorldTerrain.withStructures(DIM,currentSeed,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
            check(!fresh.structureProof(at).structures().equals(oldStructures),"actual current seed fresh start differs from old");
            settings(root,currentSeed);
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            var physicalStarts=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(at,8)){
                if(p.equals(at)){physicalStarts.put(p,savedStarts);continue;}
                var doc=oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
                if(cols.containsKey(p))doc=retainedTerrain(doc,cols.get(p));
                write(folder,doc);halo.put(p,doc.bytes());
                physicalStarts.put(p,(CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
            }
            var actualOld=fresh.retainedSavedJigsawProof(at,physicalStarts,geom,assets.templates(),stockFacts);
            check(actualOld.adapted()&&actualOld.structures().equals(oldStructures),"effective old physical stock index and beardifier");
            byte[] expectedPacket=SavedChunkFeed.decodeStock(full,BOUNDS).packet().encode();
            var lit=litStage(full,"light","full");var decorated=decoratedStage(full,cols.get(at),"initialize_light","full");
            write(folder,lit);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unbound saved loader proof admitted");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("center influence differs from stock proof")
                        ||refused.getMessage().contains("saved starts differ from stock proof"),refused.toString());}
                check(Arrays.equals(read(folder,at),lit.bytes()),"unbound source changed");
            }
            var oldPiece=(CompoundTag)((ListTag)saved.children().get("Children")).elements().getFirst();
            var originalElement=(CompoundTag)oldPiece.children().get("pool_element");
            String template=((StringTag)originalElement.children().get("location")).value();
            var alteredBox=new LinkedHashMap<>(oldPiece.children());
            int[] bb=((IntArrayTag)alteredBox.get("BB")).value().clone();bb[4]++;
            alteredBox.put("BB",new IntArrayTag(bb));
            var alteredProcessor=new LinkedHashMap<>(originalElement.children());
            alteredProcessor.put("processors",new StringTag("minecraft:not_a_stock_processor"));
            var badProcessor=new LinkedHashMap<>(oldPiece.children());badProcessor.put("pool_element",new CompoundTag(alteredProcessor));
            var inline=new LinkedHashMap<>(originalElement.children());
            inline.put("processors",new CompoundTag(Map.of("processors",new ListTag(10,List.of(new CompoundTag(
                    Map.of("processor_type",new StringTag("minecraft:nop"))))))));
            var badInline=new LinkedHashMap<>(oldPiece.children());badInline.put("pool_element",new CompoundTag(inline));
            for(var invalidPiece:List.of(new CompoundTag(alteredBox),new CompoundTag(badProcessor),new CompoundTag(badInline))){
                var children=new ArrayList<>(((ListTag)saved.children().get("Children")).elements());children.set(0,invalidPiece);
                var fields=new LinkedHashMap<>(saved.children());fields.put("Children",new ListTag(10,children));
                var invalid=with(lit,"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(id,new CompoundTag(fields))),
                        "References",oldStructures.children().get("References"))));
                write(folder,invalid);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unproved old jigsaw admitted");}
                    catch(UnsupportedOperationException refused){check(refused.getMessage().contains("no exact stock jigsaw loader proof"),refused.toString());}
                    check(Arrays.equals(read(folder,at),invalid.bytes()),"unproved old jigsaw source changed");
                }
            }
            var wrongRef=with(lit,"structures",new CompoundTag(Map.of("starts",savedStarts,
                    "References",new CompoundTag(Map.of(id,new LongArrayTag(new long[]{new ChunkPos(at.x()-8,at.z()-8).pack()}))))));
            write(folder,wrongRef);
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("wrong old saved ref admitted");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("center influence differs from retained saved jigsaw proof"),refused.toString());}
                check(Arrays.equals(read(folder,at),wrongRef.bytes()),"bad saved reference changed source");
            }
            if(id.equals("minecraft:village_plains")){
                var children=new ArrayList<>(((ListTag)saved.children().get("Children")).elements());
                int index=-1;
                for(int i=0;i<children.size();i++)if(((CompoundTag)((CompoundTag)children.get(i)).children().get("pool_element"))
                        .children().containsKey("feature")){index=i;break;}
                check(index>=0,"actual named feature jigsaw piece");
                var piece=new LinkedHashMap<>(((CompoundTag)children.get(index)).children());
                var element=new LinkedHashMap<>(((CompoundTag)piece.get("pool_element")).children());
                element.put("feature",new StringTag("minecraft:not_a_stock_feature"));piece.put("pool_element",new CompoundTag(element));
                children.set(index,new CompoundTag(piece));
                var fields=new LinkedHashMap<>(saved.children());fields.put("Children",new ListTag(10,children));
                var invalid=with(lit,"structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(id,new CompoundTag(fields))),
                        "References",oldStructures.children().get("References"))));
                write(folder,invalid);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unknown named feature admitted");}
                    catch(UnsupportedOperationException refused){check(refused.getMessage().contains("no exact stock jigsaw loader proof"),refused.toString());}
                    check(Arrays.equals(read(folder,at),invalid.bytes()),"unknown feature changed source");
                }
            }
            write(folder,lit);
            var override=root.resolve("generated/minecraft/structure/"+template.substring(10)+".nbt");
            Files.createDirectories(override.getParent());Files.write(override,new byte[]{1,2,3,4});
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("generated template override admitted");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("no exact stock jigsaw loader proof"),refused.toString());}
                check(Arrays.equals(read(folder,at),lit.bytes()),"generated override changed old source");
            }finally{Files.delete(override);}
            var stages=new ArrayList<>(List.of(lit,decorated));
            if(LegacyProtoCompletion.initialStockSpawnEmpty(currentSeed,at)){
                stages.add(without(lit,"retrogen"));stages.add(without(decorated,"retrogen"));
            }
            for(var stage:stages){
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var read=disk.readForTicket(at,new AtomicBoolean(true),gen,null);FreshStockLighting.Full got;
                    if(read instanceof TicketedStockChunks.SavedRead.Resume resume)got=resume.finish().save(drain(resume)).orElseThrow();
                    else got=((TicketedStockChunks.SavedRead.Loaded)read).body().orElseThrow();
                    check(Arrays.equals(got.document().bytes(),full.bytes())&&Arrays.equals(got.packet().encode(),expectedPacket)
                            &&Arrays.equals(read(folder,at),full.bytes()),"old loaded geometry/light changed");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var cold=disk.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),full.bytes())&&Arrays.equals(cold.packet().encode(),expectedPacket),"old loaded jigsaw cold mismatch");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"old loaded jigsaw wrote neighbor");
            }
            long unsafeSeed=currentSeed;while(LegacyProtoCompletion.initialStockSpawnEmpty(unsafeSeed,at))unsafeSeed++;
            settings(root,unsafeSeed);
            for(var unsafe:List.of(without(lit,"retrogen"),without(decorated,"retrogen"))){
                write(folder,unsafe);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("old loader bypassed positive mob draw");}
                    catch(IOException refused){check(refused.getMessage().contains("empty initial-mob proof"),refused.toString());}
                    check(Arrays.equals(read(folder,at),unsafe.bytes()),"old positive-draw source changed");
                }
            }
            write(folder,full);
            for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"old positive draw wrote neighbor");
            System.out.println("retained native old "+id+" under changed seed: "+((ListTag)saved.children().get("Children")).elements().size()+
                    " exact loader pieces, "+stages.size()+" physical/cold FULL+packet pairs "+full.bytes().length+"/"+expectedPacket.length+
                    " bytes; 288 FULL slots unchanged; unbound loader/changed BB/unknown feature or processor/inline processor/wrong refs/generated override/positive mob draw refused");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    private static ChunkNbtDocument markOldGapTerrain(ChunkNbtDocument source)throws IOException{
        var old=with(source,"status",new StringTag("minecraft:terrain"));
        var reg=VanillaWorldRegistries.v26_4_1();var rows=new ArrayList<Tag>();
        for(var sec:old.sections()){
            if(sec.y()!=-3){rows.add(sec.tag());continue;}
            var blocks=sec.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).orElseThrow();
            blocks.set(8,12,8,SurfaceAssets.state("minecraft:gold_block"));
            int voidBiome=reg.biomes().decode(new StringTag("minecraft:the_void"));
            var quart=sec.palette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes()).orElseThrow();quart.set(2,1,2,voidBiome);
            var biomes=sec.palette(RuntimePalette.Kind.BIOMES,reg.biomes()).orElseThrow();biomes.set(8,4,8,voidBiome);
            rows.add(sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes(),quart)
                    .withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),biomes).tag());
        }
        old=with(old,"sections",new ListTag(10,rows));
        var post=new ArrayList<Tag>();
        for(int y=-4;y<20;y++)post.add(y==-3?new ListTag(2,List.of(new ShortTag((short)(2<<8|4<<4|3))))
                :new ListTag(0,List.of()));
        old=with(old,"PostProcessing",new ListTag(9,post));
        var at=old.position();
        var ticks=new SavedChunkTicks.Queues(List.of(new calcite.game.ScheduledBlockTicks.Saved(SurfaceAssets.state("minecraft:deepslate"),
                new calcite.game.BlockPos((at.x()<<4)+1,-29,(at.z()<<4)+3),0,1)),
                List.of(new calcite.game.ScheduledBlockTicks.Saved(1,new calcite.game.BlockPos((at.x()<<4)+2,-27,(at.z()<<4)+4),0,2)));
        var fields=new LinkedHashMap<>(old.tag().children());fields.putAll(TICKS.pack(0,ticks).children());old=old.withTag(new CompoundTag(fields));
        var saved=SavedChunkFeed.decodeStockForLighting(with(old,"status",new StringTag("minecraft:full")),BOUNDS).world();
        saved.primeHeightmaps(EnumSet.allOf(WorldChunk.Heightmap.class));
        var maps=new LinkedHashMap<String,Tag>();
        for(var kind:WorldChunk.Heightmap.values())maps.put(kind.name(),new LongArrayTag(saved.heightWords(kind)));
        return with(old,"Heightmaps",new CompoundTag(maps));
    }
    private static void retainedJigsawGap(SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    StockWorldGeneration.Structures assets,ClimateBiomeSource source,FreshWorldTerrain oldWorld)throws Exception{
        var at=new ChunkPos(6,7);String id="minecraft:village_plains";long currentSeed=43;
        var root=Files.createTempDirectory("retained-old-village-gap");
        try{
            SavedWorldStartTest.setUp(root);settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var rawStart=oldWorld.savedStarts(CENTER).children().get(id);
            var ownerStruct=new CompoundTag(Map.of("starts",new CompoundTag(Map.of(id,rawStart)),
                    "References",new CompoundTag(Map.of(id,new LongArrayTag(new long[]{CENTER.pack()})))));
            var ownerDoc=oldGapSource(CENTER,false,"minecraft:plains",ownerStruct);
            SavedTemplateGeometry geom;
            try(var owner=SavedWorldStart.open(root)){
                geom=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));
                ownerDoc=SavedTemplateStarts.reload(ownerDoc,geom,OptionalLong.of(SEED));
            }
            var ownerSaved=(CompoundTag)ownerDoc.tag().children().get("structures");
            var actualStarts=(CompoundTag)ownerSaved.children().get("starts");var stockFacts=FeatureFacts.open(facts);
            check(SavedTemplateStarts.exactStockJigsawStart(id,CENTER,(CompoundTag)actualStarts.children().get(id),geom,assets.templates(),stockFacts).isPresent(),
                    "actual loaded old village owner");
            var fresh=FreshWorldTerrain.withStructures(DIM,currentSeed,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
            var physicalStarts=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(at,8))physicalStarts.put(p,p.equals(CENTER)?actualStarts:
                    (CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
            var retained=fresh.retainedSavedJigsawView(at,physicalStarts,geom,assets.templates(),stockFacts);
            var proof=retained.proof();
            check(proof.adapted()&&retained.world().noPlacementVillageGap(at)&&!fresh.freshRetrogenAddsBelowZeroStart(at)
                    &&!fresh.structureProof(at).structures().equals(proof.structures()),"actual old saved village gap differs from current fresh");
            settings(root,currentSeed);
            for(int mode=0;mode<3;mode++){
                boolean parked=mode>0;long activeSeed=mode==2?194:currentSeed;
                settings(root,activeSeed);
                var original=oldGapSource(at,true,"minecraft:plains",proof.structures());
                if(parked)original=markOldGapTerrain(original);
                check(parked?LegacyProtoCompletion.structuredGapTerrainSource(original,-64,24)
                        :LegacyProtoCompletion.structuredGapPreTerrainSource(original,-64,24),"old geometry gap source stage");
                var halo=new LinkedHashMap<ChunkPos,byte[]>();var controls=new ArrayList<ChunkNbtDocument>();
                for(var p:FeatureDependencyPlan.window(at,8)){
                    var doc=p.equals(at)?original:p.equals(CENTER)?ownerDoc:oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
                    write(folder,doc);controls.add(with(doc,"structures",EMPTY_STRUCTURE));if(!p.equals(at))halo.put(p,doc.bytes());
                }
                if(!parked){
                    try(var owner=SavedWorldStart.open(root)){
                        var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unbound old gap loader admitted");}
                        catch(UnsupportedOperationException denied){check(denied.getMessage().contains("center influence differs from stock proof")
                                ||denied.getMessage().contains("saved starts differ from stock proof"),denied.toString());}
                        check(Arrays.equals(read(folder,at),original.bytes()),"unbound source changed");
                    }
                    var newBelow=FreshWorldTerrain.withStructures(DIM,194,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
                    check(newBelow.freshRetrogenAddsBelowZeroStart(at)&&newBelow.savedStarts(at).children().containsKey("minecraft:mineshaft"),
                            "actual fresh wholly-below-zero candidate at old gap");
                    settings(root,194);
                    try(var owner=SavedWorldStart.open(root)){
                        owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("new below-zero start silently omitted");}
                        catch(UnsupportedOperationException denied){check(denied.getMessage().contains("native new below-zero start requires placement"),denied.toString());}
                        check(Arrays.equals(read(folder,at),original.bytes()),"fresh below-zero source changed");
                    }
                    settings(root,currentSeed);
                }
                byte[] expectedBytes,packet;
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                    var columns=drainGap(at,resume);
                    if(parked){
                        var body=columns.get(at);var reg=VanillaWorldRegistries.v26_4_1();
                        check(body.terrain().column().block(8,-36,8)==SurfaceAssets.state("minecraft:gold_block"),"old geometry parked terrain regenerated");
                        var quarts=SavedTerrainColumns.quarts(original,LEVEL);
                        for(int i=0;i<24;i++){
                            var pal=RuntimePalette.unpack(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),body.terrain().noiseBiomes().get(i));
                            for(int j=0;j<64;j++)check(pal.get(j)==quarts.get(i).get(j),"old geometry parked quart changed");
                            var biomes=original.section(i-4).orElseThrow().palette(RuntimePalette.Kind.BIOMES,reg.biomes()).orElseThrow();
                            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                                check(body.terrain().column().biome(x,(i-4)*16+y,z)==biomes.get(x,y,z),"old geometry parked upscaled biome changed");
                        }
                        var ticks=SavedChunkTicks.WORLDGEN.read(at,original.tag());
                        check(body.ticks().blocks().containsAll(ticks.blocks())&&body.ticks().fluids().containsAll(ticks.fluids())
                                &&body.terrain().postProcessing().get(1).contains(2<<8|4<<4|3),"old geometry parked tick/mark lost");
                    }
                    var result=resume.finish().save(columns).orElseThrow();
                    var control=controls.stream().filter(d->d.position().equals(at)).findFirst().orElseThrow();
                    var independent=parked?FreshStockDecoration.open(at,DIM,activeSeed,LEVEL,source,surfaces,carvers,facts,null,false,controls):
                            FreshStockDecoration.strictLegacyBorder(at,DIM,activeSeed,LEVEL,source,surfaces,carvers,facts,controls);
                    while(independent.advance()){}
                    var expected=nativeOrderedFullSections(with(LegacyProtoCompletion.merge(control,FreshStockLighting.finish(at,independent.take().orElseThrow(),true,TICKS,0),BOUNDS),
                            "structures",proof.structures()));
                    expectedBytes=expected.bytes();packet=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
                    check(Arrays.equals(result.document().bytes(),expectedBytes)&&Arrays.equals(result.packet().encode(),packet)
                            &&Arrays.equals(read(folder,at),expectedBytes),"old jigsaw gap independent actual terrain/light mismatch");
                    var oldBlocks=SavedTerrainColumns.blocks(original,LEVEL);var nextBlocks=SavedTerrainColumns.blocks(result.document(),LEVEL);
                    int changed=0;for(int i=0;i<oldBlocks.length;i++)if(oldBlocks[i]!=nextBlocks[i]){
                        check(i<64*256,"old above-zero terrain modified");changed++;
                    }
                    System.out.println("retained old canonical village gap "+(parked?"TERRAIN":"preterrain")+" seed "+activeSeed+": "+expectedBytes.length+
                            "/"+packet.length+" NBT/packet bytes, "+changed+" below-zero changed blocks, 288 FULL slots unchanged");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var cold=disk.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),expectedBytes)&&Arrays.equals(cold.packet().encode(),packet),"old jigsaw gap cold exact");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"old gap wrote physical neighbor");
            }
            settings(root,currentSeed);
            var crossing=new ChunkPos(4,8);
            physicalStarts.clear();
            for(var p:FeatureDependencyPlan.window(crossing,8))physicalStarts.put(p,p.equals(CENTER)?actualStarts:
                    (CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
            var cross=fresh.retainedSavedJigsawView(crossing,physicalStarts,geom,assets.templates(),stockFacts);
            check(cross.proof().adapted()&&!cross.world().noPlacementVillageGap(crossing),"actual canonical old placement intersects center");
            var crossed=oldGapSource(crossing,true,"minecraft:plains",cross.proof().structures());
            for(var p:FeatureDependencyPlan.window(crossing,8))write(folder,p.equals(crossing)?crossed:p.equals(CENTER)?ownerDoc:
                    oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE));
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                try{disk.readForTicket(crossing,new AtomicBoolean(true),gen,null);throw new AssertionError("old canonical intersecting village admitted");}
                catch(UnsupportedOperationException denied){check(denied.getMessage().contains("would require piece placement"),denied.toString());}
                check(Arrays.equals(read(folder,crossing),crossed.bytes()),"old intersecting source changed");
            }
            System.out.println("old canonical village gap current seed differs: three physical/cold FULL+packet pairs, unbound loader/native new below-zero start/old intersecting piece refused");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    private static final class BorderJobs extends AbstractExecutorService{
        final ArrayDeque<Runnable> pending=new ArrayDeque<>();
        void drain(){while(!pending.isEmpty())pending.removeFirst().run();}
        public void execute(Runnable task){pending.addLast(task);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
    /** Real ticket owner still schedules all work; this wrapper observes
     * the issued opaque proof, actual feature turns, parks and FULL receipt. */
    private static final class BorderWitness{
        int proofs,litProofs,columns,features,parks,promotes,resumes,loads;
        TicketedStockChunks.Storage observe(TicketedStockChunks.Storage storage){
            return (TicketedStockChunks.Storage)java.lang.reflect.Proxy.newProxyInstance(TicketedStockChunks.Storage.class.getClassLoader(),
                    new Class<?>[]{TicketedStockChunks.Storage.class},(proxy,method,args)->{
                try{
                    var value=method.invoke(storage,args);
                    if(method.getName().equals("resumePositiveStructureBorder")&&value instanceof Optional<?> found&&found.isPresent()){
                        var positive=(StockWorldGeneration.PositiveBorderResume)found.orElseThrow();proofs++;
                        if(positive instanceof StockWorldGeneration.PositiveBorderLit){litProofs++;return value;}
                        var original=((StockWorldGeneration.PositiveBorderDecoration)positive).cohort();
                        var observed=new StockWorldGeneration.Cohort(){
                            public ChunkPos nextDecoration(){return original.nextDecoration();}
                            public boolean advance(){if(original.nextDecoration()!=null)features++;boolean more=original.advance();if(more)columns++;return more;}
                            public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){return original.take();}
                            public List<StockWorldGeneration.LateDecoration> lateDecorations(){return original.lateDecorations();}
                        };
                        return Optional.of(new StockWorldGeneration.PositiveBorderDecoration(observed,positive.receipt()));
                    }
                    if(method.getName().equals("parkResumedBorder")&&Boolean.TRUE.equals(value))parks++;
                    if(method.getName().equals("readForTicket")){
                        if(value instanceof TicketedStockChunks.SavedRead.Promote)promotes++;
                        if(value instanceof TicketedStockChunks.SavedRead.Resume)resumes++;
                        if(value instanceof TicketedStockChunks.SavedRead.Loaded loaded&&loaded.body().isPresent())loads++;
                    }
                    return value;
                }catch(java.lang.reflect.InvocationTargetException error){throw error.getCause();}
            });
        }
    }
    private static void addBorder(ChunkDistanceManager graph,ChunkPos at){
        graph.addTicket(at.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
    }
    private static void dropBorder(ChunkDistanceManager graph,ChunkPos at,TicketedStockChunks chunks){
        graph.removeTicket(at.pack(),Type.PREGEN,34);while(graph.update()){}chunks.reap();
    }
    private static void heldBorder(ChunkDistanceManager graph,ChunkPos at,TicketedStockChunks chunks,BorderJobs jobs)throws Exception{
        addBorder(graph,at);chunks.advance(at);jobs.drain();chunks.advance(at);
        check(chunks.ready(at).isEmpty(),"level34 unexpectedly FULL");
    }
    private static FreshStockLighting.Full triggerFull(ChunkDistanceManager graph,ChunkPos at,TicketedStockChunks chunks,BorderJobs jobs)throws Exception{
        graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
        chunks.advance(at);jobs.drain();chunks.advance(at);
        return chunks.full(at).orElseThrow();
    }
    private static void compareFull(FreshStockLighting.Full got,FreshStockLighting.Full expected)throws IOException{
        check(Arrays.equals(got.document().bytes(),expected.document().bytes())&&Arrays.equals(got.packet().encode(),expected.packet().encode()),
                "positive border FULL differs from independent direct source");
    }
    private static ChunkNbtDocument retarget(ChunkNbtDocument source,String target){
        var marker=new LinkedHashMap<>(((CompoundTag)source.tag().children().get("retrogen")).children());
        marker.put("target_status",new StringTag("minecraft:"+target));
        if(target.equals("terrain"))marker.put("statuses_to_rerun",new ListTag(8,List.of(
                new StringTag("minecraft:biomes"),new StringTag("minecraft:terrain"))));
        if(target.equals("biomes"))marker.put("statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"))));
        return with(source,"retrogen",new CompoundTag(marker));
    }
    private static void positiveBorder(SurfaceAssets surfaces,CarverAssets carvers,Path facts,
                    StockWorldGeneration.Structures assets,ClimateBiomeSource source,FreshWorldTerrain oldWorld,String target)throws Exception{
        var at=new ChunkPos(6,7);var root=Files.createTempDirectory("positive-village-border");
        try{
            SavedWorldStartTest.setUp(root);settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var raw=oldWorld.savedStarts(CENTER).children().get("minecraft:village_plains");
            var ownerStruct=new CompoundTag(Map.of("starts",new CompoundTag(Map.of("minecraft:village_plains",raw)),
                    "References",new CompoundTag(Map.of("minecraft:village_plains",new LongArrayTag(new long[]{CENTER.pack()})))));
            var ownerDoc=oldGapSource(CENTER,false,"minecraft:plains",ownerStruct);
            SavedTemplateGeometry geom;
            try(var old=SavedWorldStart.open(root)){
                geom=new SavedTemplateGeometry(assets.assets(),old.dataPacks(),root.resolve("generated"));
                ownerDoc=SavedTemplateStarts.reload(ownerDoc,geom,OptionalLong.of(SEED));
            }
            var actualStarts=(CompoundTag)((CompoundTag)ownerDoc.tag().children().get("structures")).children().get("starts");
            var current=FreshWorldTerrain.withStructures(DIM,43,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
            var starts=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(at,8))starts.put(p,p.equals(CENTER)?actualStarts:(CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
            var retained=current.retainedSavedJigsawView(at,starts,geom,assets.templates(),FeatureFacts.open(facts));
            check(retained.proof().adapted()&&retained.world().noPlacementVillageGap(at),"actual old positive border gap");
            settings(root,43);
            var proof=retained.proof();
            for(boolean parkedTerrain:List.of(false,true)){
                var original=oldGapSource(at,true,"minecraft:plains",proof.structures());
                if(parkedTerrain)original=markOldGapTerrain(original);
                var halo=new LinkedHashMap<ChunkPos,byte[]>();
                for(var p:FeatureDependencyPlan.window(at,8)){
                    var doc=p.equals(at)?original:p.equals(CENTER)?ownerDoc:oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
                    write(folder,doc);if(!p.equals(at))halo.put(p,doc.bytes());
                }
                FreshStockLighting.Full expected;
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    var resumed=(TicketedStockChunks.SavedRead.Resume)storage.readForTicket(at,new AtomicBoolean(true),gen,null);
                    expected=resumed.finish().save(drainGap(at,resumed)).orElseThrow();
                }
                if(!target.equals("full")){
                    original=retarget(original,target);write(folder,original);
                    check(LegacyProtoCompletion.structuredGapSource(original,-64,24)
                            &&LegacyProtoCompletion.initialStockSpawnEmpty(43,at)
                            &&LegacyProtoCompletion.parkedNeedsSpawnProof(original),"actual pre-SPAWN positive gap source");
                    try(var owner=SavedWorldStart.open(root)){
                        owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                        var resumed=(TicketedStockChunks.SavedRead.Resume)storage.readForTicket(at,new AtomicBoolean(true),gen,null);
                        compareFull(resumed.finish().save(drainGap(at,resumed)).orElseThrow(),expected);
                    }
                }
                write(folder,original);
                // Physical level34 completed then withdrawn: actual owner parks the center.
                var parkWitness=new BorderWitness();
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var storage=parkWitness.observe(disk(owner,gen));var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                    try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                        heldBorder(graph,at,chunks,jobs);
                        check(Arrays.equals(read(folder,at),original.bytes()),"unaccepted positive border wrote center");
                        dropBorder(graph,at,chunks);jobs.drain();
                    }
                }
                var parked=ChunkNbtDocument.read(read(folder,at));
                boolean reached=Set.of("features","initialize_light").contains(target);
                check(parkWitness.proofs==1&&parkWitness.features==1&&parkWitness.parks==1
                        &&(reached?LegacyProtoCompletion.structuredReachedDecorationSource(parked,-64,24)
                            :LegacyProtoCompletion.structuredDecoratedRetrogenSource(parked,-64,24))
                        &&parked.status().orElse("").equals("minecraft:initialize_light")
                        &&parked.tag().children().get("structures").equals(proof.structures())
                        &&(reached?!parked.tag().children().containsKey("retrogen")
                            :parked.tag().children().get("retrogen").equals(original.tag().children().get("retrogen"))),
                        "positive physical decorated park");
                var renewWitness=new BorderWitness();
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var storage=renewWitness.observe(disk(owner,gen));var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                    try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                        heldBorder(graph,at,chunks,jobs);
                        check(Arrays.equals(read(folder,at),parked.bytes()),"cold marked positive rehold wrote source");
                        dropBorder(graph,at,chunks);jobs.drain();
                        check(Arrays.equals(read(folder,at),parked.bytes()),"already parked positive source rewritten");
                        heldBorder(graph,at,chunks,jobs);compareFull(triggerFull(graph,at,chunks,jobs),expected);
                    }
                }
                check(renewWitness.features==0&&renewWitness.proofs==2&&renewWitness.parks==0
                        &&renewWitness.promotes==1&&renewWitness.resumes==0,"cold rehold reused light-only holder");
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    compareFull(disk(owner,gen).load(at).orElseThrow(),expected);
                }
                if(!parkedTerrain&&target.equals("full")){
                    var outer=new ChunkPos(at.x()-8,at.z()-8);var before=ChunkNbtDocument.read(halo.get(outer));
                    // Direct held positive FULL must reuse the feature pass.
                    for(boolean stale:List.of(false,true)){
                        write(folder,original);var witness=new BorderWitness();
                        try(var owner=SavedWorldStart.open(root)){
                            owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                            var storage=witness.observe(disk(owner,gen));var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                            try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                                heldBorder(graph,at,chunks,jobs);
                                if(stale)write(folder,with(before,"fixture:newer",new IntTag(3243)));
                                compareFull(triggerFull(graph,at,chunks,jobs),expected);
                            }
                        }
                        check(witness.features==1&&witness.promotes==(stale?0:1)&&witness.resumes==(stale?1:0),"stale positive held receipt wrongly reused");
                        if(stale)write(folder,before);
                    }
                    // Withdrawal before completion, stale center and stale
                    // outer-slot proofs may not park an unaccepted result.
                    for(int control=0;control<3;control++){
                        write(folder,original);var witness=new BorderWitness();
                        try(var owner=SavedWorldStart.open(root)){
                            owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                            var storage=witness.observe(disk(owner,gen));var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                            try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                                addBorder(graph,at);chunks.advance(at);
                                if(control!=0){jobs.drain();chunks.advance(at);}
                                if(control==1)write(folder,with(original,"fixture:newer",new IntTag(3243)));
                                if(control==2)write(folder,with(before,"fixture:newer",new IntTag(3243)));
                                var unchanged=read(folder,at);dropBorder(graph,at,chunks);jobs.drain();
                                check(Arrays.equals(read(folder,at),unchanged)&&witness.parks==0,"stale/withdrawn positive border parked");
                            }
                        }
                        if(control==2)write(folder,before);
                    }
                }
                if(target.equals("features")&&!parkedTerrain){
                    for(String unsupported:List.of("biomes","terrain"))
                        check(!LegacyProtoCompletion.structuredGapSource(retarget(original,unsupported),-64,24),
                                "positive gap unrestricted feature target admitted");
                    // Same stock old refs, but active seed has a real positive
                    // original-mob draw. Refuse instead of removing its obligation.
                    check(!LegacyProtoCompletion.initialStockSpawnEmpty(14,at),"actual positive original-mob draw");
                    settings(root,14);write(folder,original);
                    var denied=new BorderWitness();
                    try(var owner=SavedWorldStart.open(root)){
                        owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=denied.observe(disk(owner,gen));
                        var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                        try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                            heldBorder(graph,at,chunks,jobs);
                            check(denied.proofs==0&&denied.features==0,"positive original mob pre-SPAWN border acquired work");
                            try{triggerFull(graph,at,chunks,jobs);throw new AssertionError("positive original mob early gap published");}
                            catch(IOException refused){
                                Throwable reason=refused;boolean found=false;
                                while(reason!=null){if(reason.getMessage()!=null&&reason.getMessage().contains("empty initial-mob proof"))found=true;reason=reason.getCause();}
                                check(found,refused.toString());
                            }
                            check(Arrays.equals(read(folder,at),original.bytes()),"early positive mob source changed");
                        }
                    }finally{settings(root,43);}
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"positive border wrote neighbor");
                System.out.println("positive "+(parkedTerrain?"TERRAIN":"preterrain")+" target "+target+" level34 physical park "+parked.bytes().length+
                        " bytes, cold/reheld FULL "+expected.document().bytes().length+"/"+expected.packet().encode().length+
                        " exact, one feature then zero rehold features, 288 FULL slots unchanged");
            }
            System.out.println("positive border: 2 parks/cold/rehold FULL, target "+target+
                    (target.equals("full")?", direct held + stale renewal, 3 withdrawn/stale controls":", exact past-features empty original-mob proof"));
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    private static void positiveStageBorders(Path root,Path folder,ChunkNbtDocument full,byte[] packet,
            Map<ChunkPos,byte[]> halo,Map<ChunkPos,FreshStockDecoration.Column> cols,
            SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
            FreshWorldTerrain world)throws Exception{
        // Use actual independently lit terrain for the nine columns that
        // the decorated holder retains; the other 280 slots are starts-only proof.
        for(var entry:cols.entrySet())if(!entry.getKey().equals(CENTER)){
            var at=entry.getKey();var doc=retainedTerrain(ChunkNbtDocument.read(halo.get(at)),entry.getValue());
            write(folder,doc);halo.put(at,doc.bytes());
        }
        var lit=litStage(full,"light","full");
        var dec=decoratedStage(full,cols.get(CENTER),"initialize_light","full");
        var feature=decoratedStage(full,cols.get(CENTER),"features","spawn");
        var litStages=List.of(litStage(full,"light","spawn"),lit,litStage(full,"spawn","full"),without(lit,"retrogen"));
        var decStages=List.of(feature,dec,without(feature,"retrogen"),without(dec,"retrogen"),
                retarget(feature,"initialize_light"),retarget(feature,"light"),retarget(dec,"light"));
        check(LegacyProtoCompletion.initialStockSpawnEmpty(SEED,CENTER),"actual reached positive stock empty seed");
        var expected=new FreshStockLighting.Full(SavedChunkFeed.decodeStock(full,BOUNDS).packet(),TICKS.read(CENTER,full.tag()),full);
        check(Arrays.equals(expected.packet().encode(),packet),"independent positive full packet");
        for(var group:List.of(litStages,decStages))for(var stage:group){
            boolean alreadyLit=group==litStages;
            write(folder,stage);
            var first=new BorderWitness();
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=first.observe(disk(owner,gen));
                var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                    heldBorder(graph,CENTER,chunks,jobs);
                    check(Arrays.equals(read(folder,CENTER),stage.bytes()),"positive saved stage not held byte-exact");
                    dropBorder(graph,CENTER,chunks);jobs.drain();
                }
            }
            check(first.proofs==1&&first.litProofs==(alreadyLit?1:0)&&first.columns==(alreadyLit?0:9)
                    &&first.features==0&&first.parks==0&&first.resumes==0&&first.loads==0,
                    "positive saved stage acquired wrong native work");
            check(Arrays.equals(read(folder,CENTER),stage.bytes()),"positive stage withdrawal changed physical source");
            var second=new BorderWitness();
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=second.observe(disk(owner,gen));
                var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                    heldBorder(graph,CENTER,chunks,jobs);
                    compareFull(triggerFull(graph,CENTER,chunks,jobs),expected);
                }
            }
            check(second.proofs==1&&second.litProofs==(alreadyLit?1:0)&&second.columns==(alreadyLit?0:9)
                    &&second.features==0&&second.parks==0&&second.resumes==0
                    &&second.promotes==(alreadyLit?0:1)&&second.loads==(alreadyLit?1:0),
                    "positive saved stage cold rehold repeated generator work");
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);compareFull(disk(owner,gen).load(CENTER).orElseThrow(),expected);
            }
            for(var at:halo.keySet())check(Arrays.equals(read(folder,at),halo.get(at)),"positive saved border altered neighbor");
            System.out.println("positive "+stage.status().orElseThrow()+" "+(stage.tag().children().containsKey("retrogen")?"marked":"reached")
                    +" level34/cold/rehold FULL "+full.bytes().length+"/"+packet.length+" exact, no feature/park, "+(alreadyLit?0:9)+" retained columns");
        }
        var anchor=new ChunkPos(CENTER.x()-8,CENTER.z()-8);
        var old=ChunkNbtDocument.read(halo.get(anchor));
        // Lit holder is only an exact before-image hint, not authority
        // to reuse positive starts once any physical proof slot vanished.
        for(var stage:List.of(lit,without(dec,"retrogen"))){
            write(folder,stage);
            var witness=new BorderWitness();
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=witness.observe(disk(owner,gen));
                var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                    heldBorder(graph,CENTER,chunks,jobs);clear(folder,anchor);
                    try{triggerFull(graph,CENTER,chunks,jobs);throw new AssertionError("stale positive border published missing start window");}
                    catch(IOException refused){
                        Throwable reason=refused;boolean found=false;
                        while(reason!=null){if(reason.getMessage()!=null&&reason.getMessage().contains("complete physical 17x17 slot"))found=true;reason=reason.getCause();}
                        check(found,refused.toString());
                    }
                    check(Arrays.equals(read(folder,CENTER),stage.bytes()),"stale positive stage wrote center");
                }
            }finally{write(folder,old);}
        }
        var unsafeAt=new ChunkPos(4,7);var unsafeProof=world.structureProof(unsafeAt);
        check(unsafeProof.adapted()&&!LegacyProtoCompletion.initialStockSpawnEmpty(SEED,unsafeAt),"actual unsafe positive-mob seed");
        var unsafeFull=with(with(with(full,"xPos",new IntTag(unsafeAt.x())),"zPos",new IntTag(unsafeAt.z())),
                "structures",unsafeProof.structures());
        for(var unsafe:List.of(without(litStage(unsafeFull,"light","full"),"retrogen"),
                without(decoratedStage(unsafeFull,cols.get(CENTER),"features","full"),"retrogen"))){
            write(folder,unsafe);
            var witness=new BorderWitness();
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=witness.observe(disk(owner,gen));
                var graph=new ChunkDistanceManager();var jobs=new BorderJobs();
                try(var chunks=new TicketedStockChunks(graph,storage,gen,jobs,true,TICKS,()->0L)){
                    heldBorder(graph,unsafeAt,chunks,jobs);
                    check(witness.proofs==0&&witness.features==0&&witness.columns==0,"reached positive-mob border started work");
                    try{triggerFull(graph,unsafeAt,chunks,jobs);throw new AssertionError("positive original mob border published");}
                    catch(IOException refused){
                        Throwable reason=refused;boolean found=false;
                        while(reason!=null){if(reason.getMessage()!=null&&reason.getMessage().contains("empty initial-mob proof"))found=true;reason=reason.getCause();}
                        check(found,refused.toString());
                    }
                    check(Arrays.equals(read(folder,unsafeAt),unsafe.bytes()),"positive original mob border wrote source");
                }
            }finally{write(folder,ChunkNbtDocument.read(halo.get(unsafeAt)));}
        }
        System.out.println("positive stage borders: eleven physical withdrawal/cold/rehold FULL pairs, two stale halo and two positive original-mob controls");
    }

    /** Independent stock-generated and lit physical neighbour, not a
     * status rename of a starts-only slot or a simulated feature result. */
    private static ChunkNbtDocument terminalNeighbor(ChunkPos at,FreshWorldTerrain world,
            Map<ChunkPos,FreshStockDecoration.Column> bases,String stage,String target)throws Exception{
        var actual=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var p:FeatureDependencyPlan.window(at,1)){
            var prior=bases.get(p);
            if(prior==null){
                var made=world.assemble(p);
                prior=new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures());
                bases.put(p,prior);
            }
            actual.put(p,prior);
        }
        var doc=FreshStockLighting.finish(at,actual,true,TICKS,0).document();
        doc=with(with(doc,"PostProcessing",new ListTag(0,List.of())),
                "blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
        doc=litStage(doc,stage,target);
        if(stage.equals(target))doc=without(doc,"retrogen");
        check(doc.tag().children().get("structures").equals(world.savedStructures(at)),"physical terminal start/ref mismatch");
        check(LegacyProtoCompletion.structuredTerminalLightingDependency(doc,BOUNDS),"physical terminal shape "+at);
        return doc;
    }

    private static void positiveTerminalHalo(Path root,Path folder,ChunkNbtDocument full,byte[] packet,
            Map<ChunkPos,byte[]> halo,Map<ChunkPos,FreshStockDecoration.Column> cols,
            SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
            FreshWorldTerrain world)throws Exception{
        for(var entry:cols.entrySet())if(!entry.getKey().equals(CENTER)){
            var at=entry.getKey();var doc=retainedTerrain(ChunkNbtDocument.read(halo.get(at)),entry.getValue());
            write(folder,doc);halo.put(at,doc.bytes());
        }
        var marked=new ChunkPos(CENTER.x()+1,CENTER.z());
        var spawned=new ChunkPos(CENTER.x()-1,CENTER.z()-1);
        var due=new ChunkPos(4,7);
        check(world.structureProof(due).adapted()&&!LegacyProtoCompletion.initialStockSpawnEmpty(SEED,due),
                "positive own mob obligation on physical terminal");
        var bodies=new HashMap<>(cols);
        var partials=Map.of(marked,terminalNeighbor(marked,world,bodies,"light","full"),
                spawned,terminalNeighbor(spawned,world,bodies,"spawn","spawn"),
                due,terminalNeighbor(due,world,bodies,"light","light"));
        for(var entry:partials.entrySet()){write(folder,entry.getValue());halo.put(entry.getKey(),entry.getValue().bytes());}
        var expected=new FreshStockLighting.Full(SavedChunkFeed.decodeStock(full,BOUNDS).packet(),TICKS.read(CENTER,full.tag()),full);
        check(Arrays.equals(expected.packet().encode(),packet),"independent stock village reference packet");
        var lit=litStage(full,"light","full");var decorated=decoratedStage(full,cols.get(CENTER),"initialize_light","full");
        for(var center:List.of(lit,decorated)){
            write(folder,center);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                try{storage.readForTicket(due,new AtomicBoolean(true),gen,null);throw new AssertionError("positive own mob terminal promoted");}
                catch(IOException refused){check(refused.getMessage().contains("empty initial-mob proof"),refused.toString());}
                if(center==lit)compareFull(direct(storage,gen).body().orElseThrow(),expected);
                else{
                    var r=(TicketedStockChunks.SavedRead.Resume)storage.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
                    var result=drain(r);
                    check(result.size()==9&&result.get(marked).terrain().noiseBiomes().isEmpty()
                            &&result.get(spawned).terrain().noiseBiomes().isEmpty(),"retained terminal neighbor lighting only");
                    compareFull(r.finish().save(result).orElseThrow(),expected);
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);compareFull(disk(owner,gen).load(CENTER).orElseThrow(),expected);
            }
            for(var row:halo.entrySet())check(Arrays.equals(read(folder,row.getKey()),row.getValue()),"terminal start proof wrote neighbor "+row.getKey());
            System.out.println("positive "+center.status().orElseThrow()+" actual terminal halo: 288 unchanged starts/refs and raw slots; "
                    +full.bytes().length+"/"+packet.length+" exact FULL/packet; "+(center==lit?0:9)+" light columns");
        }
        write(folder,decorated);
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
            var r=(TicketedStockChunks.SavedRead.Resume)storage.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
            var result=drain(r);var changed=with(partials.get(marked),"fixture:stale_terminal",new IntTag(3243));write(folder,changed);
            try{r.finish().save(result);throw new AssertionError("stale terminal start proof committed");}
            catch(IOException refused){check(refused.getMessage().contains("physical source changed"),refused.toString());}
            check(Arrays.equals(decorated.bytes(),read(folder,CENTER))&&Arrays.equals(changed.bytes(),read(folder,marked)),"stale source overwritten");
        }
        write(folder,lit);
        var source=partials.get(marked);
        var invalid=with(source,"isLightOn",new ByteTag((byte)0));write(folder,invalid);
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);expectRefusal(disk(owner,gen),gen,"complete physical 17x17 slot");
        }
        check(Arrays.equals(lit.bytes(),read(folder,CENTER))&&Arrays.equals(invalid.bytes(),read(folder,marked)),"invalid terminal source overwritten");
        var structures=(CompoundTag)source.tag().children().get("structures");
        var forgedFields=new LinkedHashMap<>(structures.children());
        forgedFields.put("starts",((CompoundTag)full.tag().children().get("structures")).children().get("starts"));
        var forged=with(source,"structures",new CompoundTag(forgedFields));write(folder,forged);
        check(LegacyProtoCompletion.structuredTerminalLightingDependency(forged,BOUNDS),"negative control must pass shape, not start proof");
        try(var owner=SavedWorldStart.open(root)){
            var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
            try{direct(disk(owner,gen),gen);throw new AssertionError("foreign positive start geometry accepted");}
            catch(UnsupportedOperationException|IOException refused){}
        }
        check(Arrays.equals(lit.bytes(),read(folder,CENTER))&&Arrays.equals(forged.bytes(),read(folder,marked)),"foreign start overwritten");
        System.out.println("positive terminal neighbors: stale physical source, invalid light, foreign start geometry and own positive-mob refusals");
    }

    private static ChunkNbtDocument authoredTerminalStart(ChunkPos at){
        // Same physical empty-start, stock authored solid ground as the
        // existing positive-gap halo. Settle its real light before the
        // FULL/terminal status experiments.
        var bases=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var p:FeatureDependencyPlan.window(at,1)){
            var input=oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
            var quart=SavedTerrainColumns.quarts(input,LEVEL);
            var neighborhood=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var near:FeatureDependencyPlan.window(p,1))neighborhood.put(near,quart);
            var body=TerrainHandoff.assemble(p,SavedTerrainColumns.terrain(input,LEVEL),43L,neighborhood);
            bases.put(p,new FreshStockDecoration.Column(body,new SavedChunkTicks.Queues(List.of(),List.of()),EMPTY_STRUCTURE));
        }
        var doc=FreshStockLighting.finish(at,bases,true,TICKS,0).document();
        return with(doc,"PostProcessing",new ListTag(0,List.of()));
    }

    private static void positiveGapTerminalStarts(SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures assets,ClimateBiomeSource source,FreshWorldTerrain oldWorld)throws Exception{
        var at=new ChunkPos(6,7);var root=Files.createTempDirectory("positive-gap-terminal-starts");
        try{
            SavedWorldStartTest.setUp(root);settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var raw=oldWorld.savedStarts(CENTER).children().get("minecraft:village_plains");
            var ownerStruct=new CompoundTag(Map.of("starts",new CompoundTag(Map.of("minecraft:village_plains",raw)),
                    "References",new CompoundTag(Map.of("minecraft:village_plains",new LongArrayTag(new long[]{CENTER.pack()})))));
            var ownerDoc=oldGapSource(CENTER,false,"minecraft:plains",ownerStruct);
            SavedTemplateGeometry geom;
            try(var old=SavedWorldStart.open(root)){
                geom=new SavedTemplateGeometry(assets.assets(),old.dataPacks(),root.resolve("generated"));
                ownerDoc=SavedTemplateStarts.reload(ownerDoc,geom,OptionalLong.of(SEED));
            }
            var actualStarts=(CompoundTag)((CompoundTag)ownerDoc.tag().children().get("structures")).children().get("starts");
            var current=FreshWorldTerrain.withStructures(DIM,43,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
            var starts=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(at,8))starts.put(p,p.equals(CENTER)?actualStarts:(CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
            var retained=current.retainedSavedJigsawView(at,starts,geom,assets.templates(),FeatureFacts.open(facts));
            check(retained.proof().adapted()&&retained.world().noPlacementVillageGap(at),"native old village positive gap");
            settings(root,43);
            var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1));
            var outskirts=List.of(new ChunkPos(6,14),new ChunkPos(7,14));
            check(required.size()==225&&outskirts.stream().noneMatch(required::contains),"outer slots are not active terrain dependencies");
            var outerFull=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
            var outerTerminal=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
            for(var p:outskirts){
                var full=authoredTerminalStart(p);outerFull.put(p,full);
                var terminal=with(full,"status",new StringTag(p.equals(outskirts.getFirst())?"minecraft:light":"minecraft:spawn"));
                check(LegacyProtoCompletion.structuredTerminalLightingDependency(terminal,BOUNDS),"actual unmarked terminal outer shape");
                outerTerminal.put(p,terminal);
            }
            // Exact extracted native saved_of/has_light marker-free status
            // witness, not a local reimplementation of the stage ordering.
            try(var in=Objects.requireNonNull(StructuredLitRetrogenResumeTest.class.getResourceAsStream("retrogen-terminal-status.tsv"))){
                var rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
                check(rows.size()==11,"complete native status witness");
                for(var row:rows){
                    var fields=row.split("\\|");
                    var shape=with(outerFull.get(outskirts.getFirst()),"status",new StringTag("minecraft:"+fields[0]));
                    check(LegacyProtoCompletion.structuredTerminalLightingDependency(shape,BOUNDS)==Boolean.parseBoolean(fields[1]),
                            "native terminal status mismatch "+row);
                }
            }
            var original=oldGapSource(at,true,"minecraft:plains",retained.proof().structures());
            var terrain=markOldGapTerrain(original);
            for(var center:List.of(original,terrain)){
                var halo=new LinkedHashMap<ChunkPos,byte[]>();
                for(var p:FeatureDependencyPlan.window(at,8)){
                    var doc=p.equals(at)?center:p.equals(CENTER)?ownerDoc:outerFull.containsKey(p)?outerFull.get(p)
                            :oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
                    write(folder,doc);if(!p.equals(at))halo.put(p,doc.bytes());
                }
                FreshStockLighting.Full expected;
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var r=(TicketedStockChunks.SavedRead.Resume)disk(owner,gen).readForTicket(at,new AtomicBoolean(true),gen,null);
                    expected=r.finish().save(drainGap(at,r)).orElseThrow();
                }
                write(folder,center);
                for(var p:outskirts){write(folder,outerTerminal.get(p));halo.put(p,outerTerminal.get(p).bytes());}
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var r=(TicketedStockChunks.SavedRead.Resume)disk(owner,gen).readForTicket(at,new AtomicBoolean(true),gen,null);
                    compareFull(r.finish().save(drainGap(at,r)).orElseThrow(),expected);
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    compareFull(disk(owner,gen).load(at).orElseThrow(),expected);
                }
                for(var row:halo.entrySet())check(Arrays.equals(read(folder,row.getKey()),row.getValue()),"active gap changed outer start slot");
                System.out.println("positive active "+center.status().orElseThrow()+" outer terminals: 1 true feature pass, 225 active terrain slots, "
                        +"64 outer start-only positions (2 actual LIGHT/SPAWN), 288 unchanged raw physical neighbours, "
                        +expected.document().bytes().length+"/"+expected.packet().encode().length+" exact FULL/packet");
            }
            // The same shape in an active terrain position must still refuse.
            var inner=new ChunkPos(at.x()+1,at.z());check(required.contains(inner),"inner active terrain control");
            var innerRaw=read(folder,inner);var innerTerminal=with(authoredTerminalStart(inner),"status",new StringTag("minecraft:light"));
            write(folder,original);write(folder,innerTerminal);
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                try{disk(owner,gen).readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("inner terminal admitted to active feature");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("complete physical 17x17 slot"),refused.toString());}
            }
            check(Arrays.equals(original.bytes(),read(folder,at))&&Arrays.equals(innerTerminal.bytes(),read(folder,inner)),"inner refusal changed source");
            write(folder,ChunkNbtDocument.read(innerRaw));
            var outer=outskirts.getFirst();var marked=litStage(outerFull.get(outer),"light","full");write(folder,marked);
            check(LegacyProtoCompletion.structuredTerminalLightingDependency(marked,BOUNDS),"outer marked shape control");
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                try{disk(owner,gen).readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("marked outer terminal bypassed active ownership");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("complete physical 17x17 slot"),refused.toString());}
            }
            check(Arrays.equals(original.bytes(),read(folder,at))&&Arrays.equals(marked.bytes(),read(folder,outer)),"marked refusal changed source");
            write(folder,outerTerminal.get(outer));
            // Actual post-feature physical proof CAS still owns outer starts.
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var r=(TicketedStockChunks.SavedRead.Resume)disk(owner,gen).readForTicket(at,new AtomicBoolean(true),gen,null);
                var columns=drainGap(at,r);var newer=with(outerTerminal.get(outer),"fixture:stale_outer",new IntTag(3243));write(folder,newer);
                try{r.finish().save(columns);throw new AssertionError("active gap stale outer source committed");}
                catch(IOException refused){check(refused.getMessage().contains("physical source changed"),refused.toString());}
                check(Arrays.equals(original.bytes(),read(folder,at))&&Arrays.equals(newer.bytes(),read(folder,outer)),"stale outer proof overwritten");
            }
            System.out.println("positive active gap outer terminal start proof: inner terrain, marked outer and stale physical refusals");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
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
        if(args.length==1&&args[0].equals("gap_terminal_starts")){
            positiveGapTerminalStarts(surfaces,carvers,facts,assets,source,world);System.out.println("ok");return;
        }
        if(args.length==1&&args[0].equals("gap")){gap(surfaces,carvers,facts,assets,source,world);System.out.println("ok");return;}
        if(args.length==1&&args[0].equals("empty_start")){emptyRetainedStarts(surfaces,carvers,facts,assets,source,world);System.out.println("ok");return;}
        if(args.length==1&&args[0].equals("positive_border")){
            positiveBorder(surfaces,carvers,facts,assets,source,world,"full");System.out.println("ok");return;
        }
        if(args.length==1&&args[0].equals("positive_early_border")){
            for(String target:List.of("features","initialize_light","light"))
                positiveBorder(surfaces,carvers,facts,assets,source,world,target);
            System.out.println("ok");return;
        }
        if(args.length==1&&args[0].equals("saved_gap")){
            retainedJigsawGap(surfaces,carvers,facts,assets,source,world);System.out.println("ok");return;
        }
        if(args.length==1&&args[0].equals("saved_jigsaw")){
            retainedJigsaw(surfaces,carvers,facts,assets,source,world,new ChunkPos(17,7),"minecraft:trial_chambers");
            retainedJigsaw(surfaces,carvers,facts,assets,source,world,CENTER,"minecraft:village_plains");
            System.out.println("ok");return;
        }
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
            if(args.length==1&&args[0].equals("positive_terminal_halo")){
                positiveTerminalHalo(root,folder,full,expectedPacket,halo,cols,surfaces,carvers,facts,assets,world);
                System.out.println("ok");return;
            }
            if(args.length==1&&args[0].equals("positive_stage_border")){
                positiveStageBorders(root,folder,full,expectedPacket,halo,cols,surfaces,carvers,facts,assets,world);
                System.out.println("ok");return;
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
            var reachedLit=without(lit,"retrogen");
            check(LegacyProtoCompletion.structuredReachedLightSource(reachedLit,BOUNDS)
                    &&LegacyProtoCompletion.initialStockSpawnEmpty(SEED,CENTER)
                    &&!LegacyProtoCompletion.structuredReachedLightSource(without(reachedLit,"blending_data"),BOUNDS),
                    "actual marker-free reached positive light source and old-range control");
            for(var stage:List.of(litStage(full,"light","spawn"),lit,litStage(full,"spawn","full"),reachedLit)){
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
            System.out.println("structured lit retrogen: 4 physical/cold FULL and packet pairs, "+full.bytes().length+" / "+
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
            var reachedFeatures=without(decoratedStage(full,cols.get(CENTER),"features","full"),"retrogen");
            var reachedInitialize=without(decorated,"retrogen");
            check(LegacyProtoCompletion.structuredReachedDecorationSource(reachedFeatures,-64,24)
                    &&LegacyProtoCompletion.structuredReachedDecorationSource(reachedInitialize,-64,24)
                    &&!LegacyProtoCompletion.structuredReachedDecorationSource(without(reachedFeatures,"blending_data"),-64,24),
                    "actual marker-free positive decorated source and old-range control");
            for(var stage:List.of(decoratedStage(full,cols.get(CENTER),"features","spawn"),decorated,reachedFeatures,reachedInitialize)){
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
            System.out.println("structured decorated retrogen: 4 retained 9-column light-only physical/cold FULL and packet pairs, "+
                    full.bytes().length+" / "+expectedPacket.length+" bytes exact; 288 unchanged FULL slots; 5 refusal controls");
            // Actual same village, but native original-mob draw is positive
            // here. A reached-target source is no longer upgrading and must
            // not use the marked past-SPAWN fast path.
            var unsafeAt=new ChunkPos(4,7);
            var unsafeProof=world.structureProof(unsafeAt);
            check(unsafeProof.adapted()&&!LegacyProtoCompletion.initialStockSpawnEmpty(SEED,unsafeAt)
                    &&((CompoundTag)unsafeProof.structures().children().get("References")).children().containsKey("minecraft:village_plains"),
                    "actual positive original-mob draw at adapted village");
            var unsafeFull=with(with(with(full,"xPos",new IntTag(unsafeAt.x())),"zPos",new IntTag(unsafeAt.z())),
                    "structures",unsafeProof.structures());
            var unsafeLit=without(litStage(unsafeFull,"light","full"),"retrogen");
            var unsafeDecorated=without(decoratedStage(unsafeFull,cols.get(CENTER),"features","full"),"retrogen");
            check(LegacyProtoCompletion.structuredReachedLightSource(unsafeLit,BOUNDS)
                    &&LegacyProtoCompletion.structuredReachedDecorationSource(unsafeDecorated,-64,24),"unsafe old shapes are valid");
            for(var unsafe:List.of(unsafeLit,unsafeDecorated)){
                write(folder,unsafe);
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    try{disk.readForTicket(unsafeAt,new AtomicBoolean(true),gen,null);throw new AssertionError("positive original mob step admitted");}
                    catch(IOException refused){check(refused.getMessage().contains("empty initial-mob proof"),refused.toString());}
                    check(Arrays.equals(read(folder,unsafeAt),unsafe.bytes()),"unsafe old source was written");
                }
            }
            write(folder,ChunkNbtDocument.read(halo.get(unsafeAt)));
            for(var at:halo.keySet())check(Arrays.equals(read(folder,at),halo.get(at)),"marker-free negative altered neighbor");
            System.out.println("positive marker-free reached: 3 physical/cold exact FULL+packet pairs, actual empty original-mob seed, two positive-draw refusals and two old-range shape controls");

            // The actual village start has been referenced by an earlier
            // locate. Its native i32 counter is saved metadata, not a density
            // input: the same physical geometry/ref arrays must still pass.
            var counted=withStartCount(proof.structures(),"minecraft:village_plains",7);
            var countedFull=with(full,"structures",counted);
            var countedLit=litStage(countedFull,"light","full");
            var countedDecorated=decoratedStage(countedFull,cols.get(CENTER),"initialize_light","full");
            var wrongCount=with(countedLit,"structures",withStartReferenceTag(counted,"minecraft:village_plains",new LongTag(7)));
            var negativeCount=with(countedLit,"structures",withStartCount(counted,"minecraft:village_plains",-1));
            var rawStarts=new LinkedHashMap<>(((CompoundTag)counted.children().get("starts")).children());
            var rawVillage=new LinkedHashMap<>(((CompoundTag)rawStarts.get("minecraft:village_plains")).children());
            var pieces=new ArrayList<>(((ListTag)rawVillage.get("Children")).elements());
            var rawPiece=new LinkedHashMap<>(((CompoundTag)pieces.getFirst()).children());
            int[] box=((IntArrayTag)rawPiece.get("BB")).value().clone();box[1]--;
            rawPiece.put("BB",new IntArrayTag(box));pieces.set(0,new CompoundTag(rawPiece));
            rawVillage.put("Children",new ListTag(10,pieces));rawStarts.put("minecraft:village_plains",new CompoundTag(rawVillage));
            var wrongGeometry=with(countedLit,"structures",new CompoundTag(Map.of("starts",new CompoundTag(rawStarts),"References",refs)));
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                for(var invalid:List.of(wrongCount,negativeCount,wrongGeometry)){
                    write(folder,invalid);expectRefusal(disk,gen,"saved starts differ from stock proof");
                    check(Arrays.equals(read(folder,CENTER),invalid.bytes()),"invalid counter/geometry source changed");
                }
            }
            for(var stage:List.of(countedLit,without(countedLit,"retrogen"),countedDecorated,without(countedDecorated,"retrogen"))){
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var read=disk.readForTicket(CENTER,new AtomicBoolean(true),gen,null);
                    FreshStockLighting.Full result;
                    if(read instanceof TicketedStockChunks.SavedRead.Resume resume)result=resume.finish().save(drain(resume)).orElseThrow();
                    else result=((TicketedStockChunks.SavedRead.Loaded)read).body().orElseThrow();
                    check(Arrays.equals(result.document().bytes(),countedFull.bytes())&&Arrays.equals(read(folder,CENTER),countedFull.bytes())
                            &&Arrays.equals(result.packet().encode(),expectedPacket),"saved native reference count lost");
                }
                try(var owner=SavedWorldStart.open(root)){
                    var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var got=disk.load(CENTER).orElseThrow();
                    check(Arrays.equals(got.document().bytes(),countedFull.bytes())&&Arrays.equals(got.packet().encode(),expectedPacket),"cold count lost");
                }
            }
            for(var at:halo.keySet())check(Arrays.equals(read(folder,at),halo.get(at)),"counted source wrote neighbor");
            System.out.println("native saved start reference count: four physical/cold FULL+packet pairs, 7 retained, bad type/negative/geometry refused, 288 FULL slots unchanged");
            System.out.println("ok");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
