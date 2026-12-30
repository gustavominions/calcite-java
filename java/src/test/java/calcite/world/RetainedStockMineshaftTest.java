package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.pack.ServerDataPacks;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import calcite.wire.NbtCodec;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual old native mineshaft starts and the retained light-only physical owner. */
public final class RetainedStockMineshaftTest {
    private static final String DIM="minecraft:overworld";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final Set<String> KINDS=new TreeSet<>();
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String name,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(name,value);return doc.withTag(new CompoundTag(fields));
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
    private static final CompoundTag EMPTY_STRUCTURE=new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),
            "References",new CompoundTag(Map.of())));
    private static ChunkNbtDocument retainedNeighbor(ChunkPos at,String biome){
        var doc=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("structures",EMPTY_STRUCTURE);fields.put("isLightOn",new ByteTag((byte)1));
        var reg=VanillaWorldRegistries.v26_4_1();
        int biomeId=reg.biomes().decode(new StringTag(biome));
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),biomeId);
        var blocksBiome=new RuntimePalette(RuntimePalette.Kind.BIOMES,reg.biomes().size(),biomeId);
        var sections=new ArrayList<Tag>();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),SurfaceAssets.state("minecraft:bedrock"));
        for(int y=-4;y<20;y++){
            var section=ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes(),quart)
                    .withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),blocksBiome);
            sections.add(section.tag());
        }
        fields.put("sections",new ListTag(10,sections));return doc.withTag(new CompoundTag(fields));
    }

    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RetainedStockMineshaftTest::canonical).toList());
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


    private record Case(int x,int z,long seed,String biome,String id,int count){}
    private static final List<Case> CASES=List.of(
            new Case(6,-8,20261110L,"minecraft:plains","minecraft:mineshaft",1),
            new Case(-6,8,20261110L,"minecraft:plains","minecraft:mineshaft",7),
            new Case(-1,-12,20261110L,"minecraft:badlands","minecraft:mineshaft_mesa",2),
            new Case(5,-14,20261110L,"minecraft:badlands","minecraft:mineshaft_mesa",4));
    private static CompoundTag corrupt(CompoundTag start,String type){
        var fields=new LinkedHashMap<>(start.children());var pieces=new ArrayList<>(((ListTag)fields.get("Children")).elements());
        var first=new LinkedHashMap<>(((CompoundTag)pieces.getFirst()).children());
        switch(type){
            case "box" -> {int[] b=((IntArrayTag)first.get("BB")).value().clone();b[4]+=100;first.put("BB",new IntArrayTag(b));}
            case "component" -> first.put("id",new StringTag("minecraft:jigsaw"));
            case "counter" -> fields.put("references",new LongTag(1));
            case "type" -> first.put("MST",new IntTag(2));
            case "entrance" -> first.put("Entrances",new ListTag(11,List.of(new IntArrayTag(new int[]{0,0,0,5,5,5}))));
            default -> throw new AssertionError(type);
        }
        pieces.set(0,new CompoundTag(first));fields.put("Children",new ListTag(10,pieces));return new CompoundTag(fields);
    }
    private static void proof(ByteBuffer ref,ByteArrayOutputStream out,FreshWorldTerrain.StructureProof old,CompoundTag start)throws Exception{
        compareTag(ref,out,start,"native loaded stock mineshaft start");
        var refs=(CompoundTag)old.structures().children().get("References");
        compare(ref,out,refs.children().size(),"native reference keys");
        for(var entry:refs.children().entrySet()){
            compareTag(ref,out,new StringTag(entry.getKey()),"native reference id");
            long[] keys=((LongArrayTag)entry.getValue()).value();compare(ref,out,keys.length,"native reference key count");
            for(long key:keys){compare(ref,out,(int)key,"native start x");compare(ref,out,(int)(key>>>32),"native start z");}
        }
        compare(ref,out,old.adapted()?1:0,"native adaptation NONE");
    }
    private static int runCase(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
            Case spec,ByteBuffer ref,ByteArrayOutputStream out)throws Exception{
        var at=new ChunkPos(spec.x,spec.z);String id=spec.id,biome=spec.biome;
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",biome));
        long current=43;while(!LegacyProtoCompletion.initialStockSpawnEmpty(current,at)||current==spec.seed)current++;
        var oldWorld=FreshWorldTerrain.withStructures(DIM,spec.seed,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
        var oldRaw=oldWorld.savedStarts(at).children().get(id);
        check(oldRaw instanceof CompoundTag,"actual old stock mineshaft start "+id+" at "+at);
        var rawFields=new LinkedHashMap<>(((CompoundTag)oldRaw).children());rawFields.put("references",new IntTag(spec.count));
        var start=new CompoundTag(rawFields);
        var starts=new CompoundTag(Map.of(id,start));
        var root=Files.createTempDirectory("retained-stock-mineshaft");
        try{
            SavedWorldStartTest.setUp(root);settings(root,spec.seed,biome);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            SavedTemplateGeometry geom;
            try(var owner=SavedWorldStart.open(root)){
                geom=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));
                // Verify the actual old start's saved-loader canonical shape,
                // using the same native codec as the physical retained route.
                var probe=ChunkNbtDocument.createStructureStarts(at,-4,24,new CompoundTag(Map.of("starts",starts,"References",new CompoundTag(Map.of()))));
                var normalized=SavedTemplateStarts.reload(probe,geom,OptionalLong.of(spec.seed));
                starts=(CompoundTag)((CompoundTag)normalized.tag().children().get("structures")).children().get("starts");
                start=(CompoundTag)starts.children().get(id);
            }
            var stockFacts=FeatureFacts.open(facts);
            var fresh=FreshWorldTerrain.withStructures(DIM,current,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
            var physicalStarts=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(at,8))physicalStarts.put(p,p.equals(at)?starts:(CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
            try{fresh.retainedSavedJigsawView(at,physicalStarts,geom,assets.templates(),stockFacts);throw new AssertionError("active saved terrain proof admitted old mineshaft");}
            catch(UnsupportedOperationException expected){check(expected.getMessage().contains("no exact stock jigsaw loader proof"),expected.toString());}
            var retained=fresh.retainedSavedJigsawView(at,physicalStarts,geom,assets.templates(),stockFacts,true);
            var actualOld=retained.proof();
            var oldStructures=actualOld.structures();
            check(actualOld.terminalPositive()&&!actualOld.adapted(),"native old metadata with no beardifier");
            check(!fresh.structureProof(at).structures().equals(oldStructures),"new seed predicts something else");
            proof(ref,out,actualOld,start);
            var children=((ListTag)start.children().get("Children")).elements();
            int countPieces=children.size();
            for(var child:children)KINDS.add(((StringTag)((CompoundTag)child).children().get("id")).value());
            // A selected-pack replacement cannot authenticate an old native
            // stock definition, regardless of the piece fields.
            var pack=root.resolve("datapacks/mineshaft_probe");
            var override=pack.resolve("data/minecraft/worldgen/structure/"+id.substring(10)+".json");
            Files.createDirectories(override.getParent());
            Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"override\",\"min_format\":121,\"max_format\":121}}");
            Files.writeString(override,"{}");
            try {
                var selected=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/mineshaft_probe"),List.of())),LevelData.VANILLA_FEATURES);
                check(selected.resource("minecraft","worldgen/structure/"+id.substring(10)+".json").isPresent(),"actual selected stock replacement");
                var foreign=new SavedTemplateGeometry(assets.assets(),selected,root.resolve("generated"));
                check(SavedTemplateStarts.exactStockMineshaftStart(id,at,start,foreign).isEmpty(),"selected pack granted old stock receipt");
            }finally{
                try(var files=Files.walk(pack)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}
            }
            // Old already-settled geometry is not a request to place the
            // templates again. Generate an independent old stock base and
            // physically retain its canonical native start/ref map.
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var p:FeatureDependencyPlan.window(at,1)){
                var made=oldWorld.assemble(p);
                cols.put(p,new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures()));
            }
            var full=FreshStockLighting.finish(at,cols,true,TICKS,0).document();
            full=with(with(full,"PostProcessing",new ListTag(0,List.of())),
                    "blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
            full=with(full,"structures",oldStructures);
            settings(root,current,biome);
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var p:FeatureDependencyPlan.window(at,8)){
                if(p.equals(at))continue;
                var doc=retainedNeighbor(p,biome);
                if(cols.containsKey(p))doc=retainedTerrain(doc,cols.get(p));
                write(folder,doc);halo.put(p,doc.bytes());
            }
            byte[] expectedPacket=SavedChunkFeed.decodeStock(full,BOUNDS).packet().encode();
            var lit=litStage(full,"light","full");var decorated=decoratedStage(full,cols.get(at),"initialize_light","full");
            write(folder,lit);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                try{storage.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unbound old mineshaft loader admitted");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("center influence differs from stock proof")
                        ||refused.getMessage().contains("saved starts differ from stock proof"),refused.toString());}
                check(Arrays.equals(read(folder,at),lit.bytes()),"unbound source changed");
            }
            for(String mode:List.of("box","component","counter","type","entrance")){
                var bad=new CompoundTag(Map.of("starts",new CompoundTag(Map.of(id,corrupt(start,mode))),
                        "References",oldStructures.children().get("References")));
                var invalid=with(lit,"structures",bad);
                write(folder,invalid);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    try{storage.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid old mineshaft admitted "+mode);}
                    catch(UnsupportedOperationException refused){check(refused.getMessage().contains("no exact stock mineshaft loader proof"),refused.toString());}
                    check(Arrays.equals(read(folder,at),invalid.bytes()),"invalid old source changed");
                }
            }
            var wrongReference=with(lit,"structures",new CompoundTag(Map.of("starts",starts,
                    "References",new CompoundTag(Map.of(id,new LongArrayTag(new long[]{new ChunkPos(at.x()-8,at.z()-8).pack()}))))));
            write(folder,wrongReference);
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                try{storage.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("wrong reference admitted without beardifier");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("center influence differs from retained saved jigsaw proof"),refused.toString());}
                check(Arrays.equals(read(folder,at),wrongReference.bytes()),"wrong reference changed old source");
            }

            for(var stage:List.of(lit,decorated,without(lit,"retrogen"),without(decorated,"retrogen"))){
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    var read=storage.readForTicket(at,new AtomicBoolean(true),gen,null);FreshStockLighting.Full got;
                    if(read instanceof TicketedStockChunks.SavedRead.Resume resume)got=resume.finish().save(drain(resume)).orElseThrow();
                    else got=((TicketedStockChunks.SavedRead.Loaded)read).body().orElseThrow();
                    check(Arrays.equals(got.document().bytes(),full.bytes())&&Arrays.equals(got.packet().encode(),expectedPacket)
                            &&Arrays.equals(read(folder,at),full.bytes()),"old retained stock mineshaft geometry/light changed");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    var cold=storage.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),full.bytes())&&Arrays.equals(cold.packet().encode(),expectedPacket),"old stock mineshaft cold mismatch");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"old stock mineshaft wrote neighbor");
            }
            System.out.printf("%s %s: %d native pieces; four exact physical FULLs %d bytes / packet %d; %d retained neighbors%n",
                    id,at,countPieces,full.bytes().length,expectedPacket.length,halo.size());
            return countPieces;
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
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
        for(var spec:CASES)n+=runCase(surfaces,carvers,facts,assets,spec,ref,out);
        if(ref!=null)check(!ref.hasRemaining(),"trailing native template data");

        check(KINDS.equals(Set.of("minecraft:msroom","minecraft:mscorridor","minecraft:mscrossing","minecraft:msstairs")),
                "all four native mineshaft kinds");
        check(n==461&&out.size()==52184&&sha(out.toByteArray()).equals(
                "41b94a75100b19683d208e3f00e9e274a573c12dbf1148020cebc6ebd4712e60"),"pinned native stock mineshaft transcript");
        System.out.printf("%d complete native stock mineshaft pieces; %d canonical bytes SHA-256 %s%n",n,out.size(),sha(out.toByteArray()));
    }
}
