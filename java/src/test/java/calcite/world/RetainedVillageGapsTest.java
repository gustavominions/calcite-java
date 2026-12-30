package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual all-stock village immutable reference-only retained active cuts. */
public final class RetainedVillageGapsTest {
    private static final String DIM="minecraft:overworld";
    private static final long SEED=42;
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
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
    private static void write(Path folder,ChunkNbtDocument doc)throws Exception{
        var at=doc.position();
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,71);}
    }
    private static byte[] read(Path folder,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void settings(Path root,long seed,String biome)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        var image=WorldTimeFiles.Image.capture(file);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(prior.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag(biome))))))));
        fields.put("dimensions",new CompoundTag(dims));fields.put("generate_structures",new ByteTag((byte)1));
        fields.put("seed",new LongTag(seed));WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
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
    private static ChunkNbtDocument outerFullTemplate(ChunkPos at,String biome)throws IOException{
        var doc=oldGapSource(at,false,biome,EMPTY_STRUCTURE);
        var sections=new ArrayList<Tag>();
        for(var sec:doc.sections()){
            var fields=new LinkedHashMap<>(sec.tag().children());fields.remove("noise_biomes");
            sections.add(new CompoundTag(fields));
        }
        doc=with(doc,"sections",new ListTag(10,sections));
        var body=SavedChunkFeed.decodeStock(doc,BOUNDS).world();
        body.primeHeightmaps(EnumSet.allOf(WorldChunk.Heightmap.class));
        var maps=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            maps.put(kind.name(),new LongArrayTag(body.heightWords(kind)));
        doc=with(doc,"Heightmaps",new CompoundTag(maps));
        check(LegacyProtoCompletion.outerVillageGapDependency(doc,BOUNDS),"actual canonical outer FULL fixture");
        return doc;
    }
    /** Independent legacy control supplies its normal required transient
     * quart palettes derived from the actual native FULL block biome cut;
     * the physical positive source remains unmodified. */
    private static ChunkNbtDocument controlQuarts(ChunkNbtDocument doc){
        var quarts=SavedTerrainColumns.quarts(doc,LEVEL);
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var sections=new ArrayList<Tag>();
        for(var sec:doc.sections())sections.add(sec.withPalette(RuntimePalette.Kind.NOISE_BIOMES,
                registry,quarts.get(sec.y()-(LEVEL.minY()>>4))).tag());
        return with(doc,"sections",new ListTag(10,sections));
    }
    private static ChunkNbtDocument at(ChunkNbtDocument full,ChunkPos pos){
        var fields=new LinkedHashMap<>(full.tag().children());
        fields.put("xPos",new IntTag(pos.x()));fields.put("zPos",new IntTag(pos.z()));
        return full.withTag(new CompoundTag(fields));
    }
    private static void clear(Path folder,ChunkPos pos)throws IOException{
        try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){file.clear(pos,71);}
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
    private static TicketedStockChunks.Storage disk(SavedWorldStart owner,StockWorldGeneration gen)throws IOException{
        return owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RetainedVillageGapsTest::canonical).toList());
        return tag;
    }
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void compare(ByteBuffer reference,ByteArrayOutputStream out,int n,String label){
        word(out,n);if(reference!=null){int want=reference.getInt();if(want!=n)throw new AssertionError(label+" expected "+want+" got "+n);}
    }
    private static void compareTag(ByteBuffer reference,ByteArrayOutputStream out,Tag tag,String label)throws Exception{
        byte[] payload=NbtCodec.writeNetwork(canonical(tag));
        if(reference!=null){
            byte[] bytes=new byte[reference.getInt()];reference.get(bytes);
            var want=NbtCodec.readNetwork(bytes);
            check(Arrays.equals(payload,NbtCodec.writeNetwork(canonical(want))),label+" native tag differs");
        }
        word(out,payload.length);out.write(payload);
    }
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}

    private record Case(String biome,String id,int x,int z,int count){}
    private static final List<Case> CASES=List.of(
            new Case("minecraft:plains","minecraft:village_plains",6,7,1),
            new Case("minecraft:desert","minecraft:village_desert",6,8,2),
            new Case("minecraft:savanna","minecraft:village_savanna",9,7,3),
            new Case("minecraft:snowy_plains","minecraft:village_snowy",4,10,4),
            new Case("minecraft:taiga","minecraft:village_taiga",7,7,5));
    private static final ChunkPos START=new ChunkPos(9,11);

    private static void proof(ByteBuffer ref,ByteArrayOutputStream out,FreshWorldTerrain.StructureProof old,
                              ChunkPos at,CompoundTag start,int count)throws Exception{
        compareTag(ref,out,start,"native loaded old village");
        var refs=(CompoundTag)old.structures().children().get("References");
        compare(ref,out,refs.children().size(),"native reference keys");
        for(var entry:refs.children().entrySet()){
            compareTag(ref,out,new StringTag(entry.getKey()),"native reference id");
            long[] keys=((LongArrayTag)entry.getValue()).value();compare(ref,out,keys.length,"native reference key count");
            for(long key:keys){compare(ref,out,(int)key,"native start x");compare(ref,out,(int)(key>>>32),"native start z");}
        }
        var density=old.density();compare(ref,out,density.rigids().size(),"native retained rigid count");
        for(var rigid:density.rigids()){
            var b=rigid.box();
            for(int n:new int[]{b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ(),rigid.adjustment(),rigid.groundDelta()})
                compare(ref,out,n,"native retained rigid");
        }
        compare(ref,out,density.junctions().size(),"native retained junction count");
        for(var j:density.junctions())for(int n:new int[]{j.x(),j.groundY(),j.z()})compare(ref,out,n,"native retained junction");
        var beard=new StructureBeardifier(density.rigids(),density.junctions());
        for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            float value=beard.value((at.x()<<4)+x,y,(at.z()<<4)+z);
            // These genuine villages lie above zero, so the preserved old
            // terrain encloses their entire density influence.
            if(y<0)check(value==0f,"old village density reached below zero");
            compare(ref,out,Float.floatToRawIntBits(value),"native retained village density");
        }
        compare(ref,out,WorldgenRandom.xoroshiro(17L+count).nextInt(),"native no-placement unchanged RNG");
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1));
        compare(ref,out,required.size(),"source-derived native rank terrain cut");
        var outer=outerSlots(at);
        compare(ref,out,outer.size(),"source-derived native rank exterior count");
        for(var p:outer){compare(ref,out,p.x(),"native outer x");compare(ref,out,p.z(),"native outer z");}
    }

    private static List<ChunkPos> outerSlots(ChunkPos at){
        return FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1)).stream()
                .filter(p->Math.abs((long)p.x()-at.x())>8||Math.abs((long)p.z()-at.z())>8)
                .sorted(Comparator.comparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x)).toList();
    }
    private static List<ChunkPos> allPhysical(ChunkPos at){
        var result=new ArrayList<>(FeatureDependencyPlan.window(at,8));
        result.addAll(outerSlots(at));return result;
    }

    private static Map<ChunkPos,CompoundTag> physicalStarts(ChunkPos at,CompoundTag actualStarts){
        var physical=new LinkedHashMap<ChunkPos,CompoundTag>();
        for(var p:FeatureDependencyPlan.window(at,8))physical.put(p,p.equals(START)?actualStarts:(CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
        return physical;
    }

    private static int runCase(Case spec,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
                               ByteBuffer ref,ByteArrayOutputStream out)throws Exception{
        var at=new ChunkPos(spec.x,spec.z);var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",spec.biome));
        var oldWorld=FreshWorldTerrain.withStructures(DIM,SEED,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
        var raw=(CompoundTag)oldWorld.savedStarts(START).children().get(spec.id);
        var fields=new LinkedHashMap<>(raw.children());fields.put("references",new IntTag(spec.count));
        var starts=new CompoundTag(Map.of(spec.id,new CompoundTag(fields)));
        var ownerStruct=new CompoundTag(Map.of("starts",starts,"References",new CompoundTag(Map.of(spec.id,new LongArrayTag(new long[]{START.pack()})))));
        var root=Files.createTempDirectory("retained-stock-village-gap");
        try{
            SavedWorldStartTest.setUp(root);settings(root,SEED,spec.biome);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var ownerDoc=oldGapSource(START,false,spec.biome,ownerStruct);
            SavedTemplateGeometry geom;
            try(var owner=SavedWorldStart.open(root)){
                geom=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));
                ownerDoc=SavedTemplateStarts.reload(ownerDoc,geom,OptionalLong.of(SEED));
            }
            var actualStarts=(CompoundTag)((CompoundTag)ownerDoc.tag().children().get("structures")).children().get("starts");
            var stockFacts=FeatureFacts.open(facts);
            var start=(CompoundTag)actualStarts.children().get(spec.id);
            check(SavedTemplateStarts.exactStockJigsawStart(spec.id,START,start,geom,assets.templates(),stockFacts).isPresent(),"actual canonical village loader");
            long current=43;
            FreshWorldTerrain fresh;
            for(;;current++){
                if(!LegacyProtoCompletion.initialStockSpawnEmpty(current,at))continue;
                fresh=FreshWorldTerrain.withStructures(DIM,current,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
                if(!fresh.freshRetrogenAddsBelowZeroStart(at))break;
            }
            var retained=fresh.retainedSavedJigsawView(at,physicalStarts(at,actualStarts),geom,assets.templates(),stockFacts);
            var receipt=retained.proof();
            check(receipt.adapted()&&retained.world().noPlacementVillageGap(at)&&!fresh.structureProof(at).structures().equals(receipt.structures()),
                    "genuine old variant differs from current stock prediction");
            proof(ref,out,receipt,at,start,spec.count);
            int pieces=((ListTag)start.children().get("Children")).elements().size();
            // The existing plains physical baseline has already been proved;
            // this independent native witness also covers its actual gap.
            if(spec.id.equals("minecraft:village_plains"))return pieces;
            settings(root,current,spec.biome);
            var outside=outerSlots(at);
            var outsideFull=outside.isEmpty()?null:outerFullTemplate(at,spec.biome);
            for(boolean parked:new boolean[]{false,true}){
                var original=oldGapSource(at,true,spec.biome,receipt.structures());
                if(parked)original=markOldGapTerrain(original);
                check(parked?LegacyProtoCompletion.structuredGapTerrainSource(original,-64,24)
                        :LegacyProtoCompletion.structuredGapPreTerrainSource(original,-64,24),"variant physical source stage");
                var halo=new LinkedHashMap<ChunkPos,byte[]>();var controls=new ArrayList<ChunkNbtDocument>();
                for(var p:allPhysical(at)){
                    var doc=p.equals(at)?original:p.equals(START)?ownerDoc:outside.contains(p)?at(outsideFull,p):
                            oldGapSource(p,false,spec.biome,EMPTY_STRUCTURE);
                    write(folder,doc);
                    controls.add(with(outside.contains(p)?controlQuarts(doc):doc,"structures",EMPTY_STRUCTURE));
                    if(!p.equals(at))halo.put(p,doc.bytes());
                }
                if(!parked){
                    try(var owner=SavedWorldStart.open(root)){
                        var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unbound variant old geometry admitted");}
                        catch(UnsupportedOperationException denied){check(denied.getMessage().contains("center influence differs from stock proof")
                                ||denied.getMessage().contains("saved starts differ from stock proof"),denied.toString());}
                        check(Arrays.equals(read(folder,at),original.bytes()),"unbound old geometry changed source");
                    }
                }
                if(!parked&&!outside.isEmpty()){
                    var edge=outside.getFirst();var valid=ChunkNbtDocument.read(halo.get(edge));
                    var badRows=List.of(with(valid,"status",new StringTag("minecraft:terrain")),
                            with(valid,"DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1-1)),
                            with(valid,"block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:chest")))))),
                            with(valid,"xPos",new IntTag(edge.x()+1)));
                    for(var bad:badRows){
                        // Deliberately malformed coordinates still go into the
                        // original physical MCA slot, not their claimed slot.
                        try(var file=AnvilRegionFile.open(folder,edge.regionX(),edge.regionZ(),true)){
                            file.write(edge,bad.bytes(),AnvilCompression.DEFLATE,71);
                        }
                        try(var owner=SavedWorldStart.open(root)){
                            owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                            try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid outer FULL dependency admitted");}
                            catch(UnsupportedOperationException|IOException denied){check(denied.getMessage().contains("outer physical FULL dependency")
                                    ||denied.getMessage().contains("current physical slot")||denied.getMessage().contains("position differs"),denied.toString());}
                            check(Arrays.equals(read(folder,at),original.bytes()),"invalid outer dependency changed center");
                        }
                        write(folder,valid);
                    }
                    clear(folder,edge);
                    try(var owner=SavedWorldStart.open(root)){
                        owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                        try{disk.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("missing outer FULL dependency admitted");}
                        catch(UnsupportedOperationException denied){check(denied.getMessage().contains("outer physical FULL dependency"),denied.toString());}
                        check(Arrays.equals(read(folder,at),original.bytes()),"missing outer dependency changed center");
                    }
                    write(folder,valid);
                    try(var owner=SavedWorldStart.open(root)){
                        owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                        var stale=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                        var generated=drainGap(at,stale);
                        var newer=with(valid,"fixture:new_outer",new IntTag(289));
                        write(folder,newer);
                        try{stale.finish().save(generated);throw new AssertionError("stale outer FULL source was published");}
                        catch(IOException denied){check(denied.getMessage().contains("physical source changed"),denied.toString());}
                        check(Arrays.equals(read(folder,at),original.bytes())&&Arrays.equals(read(folder,edge),newer.bytes()),"stale outer receipt overwrote source");
                    }
                    write(folder,valid);
                }
                byte[] expectedBytes,packet;
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var resume=(TicketedStockChunks.SavedRead.Resume)disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                    var columns=drainGap(at,resume);
                    if(parked){
                        var body=columns.get(at);var reg=VanillaWorldRegistries.v26_4_1();
                        check(body.terrain().column().block(8,-36,8)==SurfaceAssets.state("minecraft:gold_block"),"parked variant terrain regenerated");
                        var quarts=SavedTerrainColumns.quarts(original,LEVEL);
                        for(int i=0;i<24;i++){
                            var pal=RuntimePalette.unpack(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),body.terrain().noiseBiomes().get(i));
                            for(int j=0;j<64;j++)check(pal.get(j)==quarts.get(i).get(j),"parked variant quart changed");
                        }
                        var ticks=SavedChunkTicks.WORLDGEN.read(at,original.tag());
                        check(body.ticks().blocks().containsAll(ticks.blocks())&&body.ticks().fluids().containsAll(ticks.fluids())
                                &&body.terrain().postProcessing().get(1).contains(2<<8|4<<4|3),"parked variant ticks/mark lost");
                    }
                    var result=resume.finish().save(columns).orElseThrow();
                    var control=controls.stream().filter(d->d.position().equals(at)).findFirst().orElseThrow();
                    var independent=parked?FreshStockDecoration.open(at,DIM,current,LEVEL,source,surfaces,carvers,facts,null,false,controls):
                            FreshStockDecoration.strictLegacyBorder(at,DIM,current,LEVEL,source,surfaces,carvers,facts,controls);
                    while(independent.advance()){}
                    var expected=nativeOrderedFullSections(with(LegacyProtoCompletion.merge(control,
                            FreshStockLighting.finish(at,independent.take().orElseThrow(),true,TICKS,0),BOUNDS),"structures",receipt.structures()));
                    expectedBytes=expected.bytes();packet=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
                    check(Arrays.equals(result.document().bytes(),expectedBytes)&&Arrays.equals(result.packet().encode(),packet)
                            &&Arrays.equals(read(folder,at),expectedBytes),"variant retained gap independent actual terrain/light mismatch");
                    var oldBlocks=SavedTerrainColumns.blocks(original,LEVEL);var nextBlocks=SavedTerrainColumns.blocks(result.document(),LEVEL);
                    int changed=0;
                    for(int i=0;i<oldBlocks.length;i++)if(oldBlocks[i]!=nextBlocks[i]){
                        check(i<64*256,"variant above-zero old terrain modified");changed++;
                    }
                    System.out.printf("%s %s seed %d: %d/%d NBT/packet bytes, %d below-zero changes; %d retained slots incl %d outer%n",
                            spec.id,parked?"TERRAIN":"preterrain",current,expectedBytes.length,packet.length,changed,halo.size(),outside.size());
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    var cold=disk.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),expectedBytes)&&Arrays.equals(cold.packet().encode(),packet),"variant gap cold exact");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"variant gap wrote neighbor");
            }
            // Find an actual intersecting old village piece, not a forged
            // receipt, with no new fresh below-zero placement at its center.
            ChunkPos crossing=null;FreshWorldTerrain.StructureProof crossed=null;
            outer:for(var tag:((ListTag)start.children().get("Children")).elements()){
                int[] b=((IntArrayTag)((CompoundTag)tag).children().get("BB")).value();
                for(int z=b[2]>>4;z<=b[5]>>4;z++)for(int x=b[0]>>4;x<=b[3]>>4;x++){
                    var q=new ChunkPos(x,z);
                    if(q.equals(START)||Math.max(Math.abs(x-START.x()),Math.abs(z-START.z()))>8
                            ||fresh.freshRetrogenAddsBelowZeroStart(q))continue;
                    var cross=fresh.retainedSavedJigsawView(q,physicalStarts(q,actualStarts),geom,assets.templates(),stockFacts);
                    if(cross.proof().adapted()&&!cross.world().noPlacementVillageGap(q)){
                        crossing=q;crossed=cross.proof();break outer;
                    }
                }
            }
            check(crossing!=null,"actual intersecting control found");
            var original=oldGapSource(crossing,true,spec.biome,crossed.structures());
            var crossingOutside=outerSlots(crossing);
            var crossingFull=crossingOutside.isEmpty()?null:outerFullTemplate(crossing,spec.biome);
            for(var p:allPhysical(crossing))write(folder,p.equals(crossing)?original:p.equals(START)?ownerDoc:
                    crossingOutside.contains(p)?at(crossingFull,p):oldGapSource(p,false,spec.biome,EMPTY_STRUCTURE));
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                try{disk.readForTicket(crossing,new AtomicBoolean(true),gen,null);throw new AssertionError("intersecting village admitted");}
                catch(UnsupportedOperationException denied){check(denied.getMessage().contains("would require piece placement"),denied.toString());}
                check(Arrays.equals(read(folder,crossing),original.bytes()),"intersecting variant source changed");
            }
            check(!LegacyProtoCompletion.stockVillageGapReferences(Set.of(spec.id,"minecraft:mineshaft")),"mixed other structure admitted");
            check(!LegacyProtoCompletion.stockVillageGapReferences(Set.of(spec.id,spec.id.equals("minecraft:village_plains")?"minecraft:village_desert":"minecraft:village_plains")),
                    "mixed distinct village keys admitted");
            return pieces;
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    public static void main(String[] args)throws Exception{
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:keys)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var surfaces=SurfaceAssets.open(Path.of(System.getenv(keys[0])));var carvers=CarverAssets.open(Path.of(System.getenv(keys[1])));
        var facts=Path.of(System.getenv(keys[2]));var verified=VerifiedVanillaBundle.open(Path.of(System.getenv(keys[4])));
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(System.getenv(keys[3])),verified),JigsawPools.openStock(verified),StockStructureTemplates.open(verified));
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var out=new ByteArrayOutputStream();int n=0;
        for(var spec:CASES)n+=runCase(spec,surfaces,carvers,facts,assets,ref,out);
        if(ref!=null)check(!ref.hasRemaining(),"trailing native village gap data");
        String digest=sha(out.toByteArray());
        check(n==419&&out.size()==2_192_523&&digest.equals("54b36d5d4c2d40f8ffa76f75bcb32977aff1943a310ce976c32a9c9e735ed7bb"),
                "pinned native retained village gap transcript");
        System.out.printf("%d native pieces, %d canonical native bytes SHA-256 %s%n",n,out.size(),digest);
    }
}
