package calcite.world;

import calcite.runtime.TicketedStockChunks;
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

/** Actual old native stronghold starts and the retained light-only physical owner. */
public final class RetainedStockStrongholdTest {
    private static final String DIM="minecraft:overworld";
    private static final long SEED=20261110;
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final CompoundTag BIOME=new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains")));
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

    private static final String ID="minecraft:stronghold";
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RetainedStockStrongholdTest::canonical).toList());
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

    private static CompoundTag structures(ChunkPos at,CompoundTag start){
        return new CompoundTag(Map.of("starts",new CompoundTag(Map.of(ID,start)),
                "References",new CompoundTag(Map.of(ID,new LongArrayTag(new long[]{at.pack()})))));
    }
    private static CompoundTag corrupt(CompoundTag start,String type){
        var fields=new LinkedHashMap<>(start.children());var pieces=new ArrayList<>(((ListTag)fields.get("Children")).elements());
        var first=new LinkedHashMap<>(((CompoundTag)pieces.getFirst()).children());
        switch(type){
            case "box" -> {int[] b=((IntArrayTag)first.get("BB")).value().clone();b[4]++;first.put("BB",new IntArrayTag(b));}
            case "component" -> first.put("id",new StringTag("minecraft:jigsaw"));
            case "counter" -> fields.put("references",new LongTag(1));
            case "flag" -> first.put("Source",new ByteTag((byte)0));
            default -> throw new AssertionError(type);
        }
        pieces.set(0,new CompoundTag(first));fields.put("Children",new ListTag(10,pieces));return new CompoundTag(fields);
    }
    private static void proof(ByteBuffer ref,ByteArrayOutputStream out,FreshWorldTerrain.StructureProof old,ChunkPos at,CompoundTag start)throws Exception{
        compareTag(ref,out,start,"native loaded stronghold");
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
        var beard=new StructureBeardifier(density.rigids(),density.junctions());
        for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            compare(ref,out,Float.floatToRawIntBits(beard.value((at.x()<<4)+x,y,(at.z()<<4)+z)),"native retained density at "+x+","+y+","+z);
    }
    private static int runCase(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
            ClimateBiomeSource source,FreshWorldTerrain oldWorld,ChunkPos at,int count,ByteBuffer ref,ByteArrayOutputStream out,Set<String> kinds)throws Exception{
        long current=43;while(!LegacyProtoCompletion.initialStockSpawnEmpty(current,at))current++;
        var oldRaw=oldWorld.savedStarts(at).children().get(ID);
        check(oldRaw instanceof CompoundTag,"actual old stronghold start at "+at);
        var rawFields=new LinkedHashMap<>(((CompoundTag)oldRaw).children());rawFields.put("references",new IntTag(count));
        var start=new CompoundTag(rawFields);
        var oldStructures=structures(at,start);
        var root=Files.createTempDirectory("retained-stock-stronghold");
        try{
            SavedWorldStartTest.setUp(root);settings(root,SEED);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var p:FeatureDependencyPlan.window(at,1)){
                var made=oldWorld.assemble(p);
                cols.put(p,new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures()));
            }
            var full=FreshStockLighting.finish(at,cols,true,TICKS,0).document();
            full=with(with(full,"PostProcessing",new ListTag(0,List.of())),
                    "blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
            full=with(full,"structures",oldStructures);
            SavedTemplateGeometry geom;
            try(var owner=SavedWorldStart.open(root)){
                geom=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));
                var loaded=SavedTemplateStarts.reload(full,geom,OptionalLong.of(SEED));
                check(loaded.tag().equals(full.tag()),"native canonical stock saved stronghold");
            }
            var stockFacts=FeatureFacts.open(facts);
            var fresh=FreshWorldTerrain.withStructures(DIM,current,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
            check(!fresh.structureProof(at).structures().equals(oldStructures),"new seed predicts something else");
            settings(root,current);
            var halo=new LinkedHashMap<ChunkPos,byte[]>();var physicalStarts=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var p:FeatureDependencyPlan.window(at,8)){
                if(p.equals(at)){physicalStarts.put(p,(CompoundTag)oldStructures.children().get("starts"));continue;}
                var doc=oldGapSource(p,false,"minecraft:plains",EMPTY_STRUCTURE);
                if(cols.containsKey(p))doc=retainedTerrain(doc,cols.get(p));
                write(folder,doc);halo.put(p,doc.bytes());
                physicalStarts.put(p,(CompoundTag)EMPTY_STRUCTURE.children().get("starts"));
            }
            // The previous root only understood old retained stock jigsaws:
            // this non-jigsaw receipt must still fail in active preterrain or
            // TERRAIN work before the terminal-only owner can be selected.
            try{fresh.retainedSavedJigsawView(at,physicalStarts,geom,assets.templates(),stockFacts);throw new AssertionError("old active proof admitted stronghold");}
            catch(UnsupportedOperationException expected){check(expected.getMessage().contains("no exact stock jigsaw loader proof"),expected.toString());}
            var retained=fresh.retainedSavedJigsawView(at,physicalStarts,geom,assets.templates(),stockFacts,true);
            var actualOld=retained.proof();
            check(actualOld.adapted()&&actualOld.structures().equals(oldStructures),"retained native stronghold geometry");
            proof(ref,out,actualOld,at,start);
            var children=((ListTag)start.children().get("Children")).elements();
            int countPieces=children.size();
            for(var child:children)kinds.add(((StringTag)((CompoundTag)child).children().get("id")).value());
            byte[] expectedPacket=SavedChunkFeed.decodeStock(full,BOUNDS).packet().encode();
            var lit=litStage(full,"light","full");var decorated=decoratedStage(full,cols.get(at),"initialize_light","full");
            write(folder,lit);
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                try{storage.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("unbound old stronghold loader admitted");}
                catch(UnsupportedOperationException refused){check(refused.getMessage().contains("center influence differs from stock proof")
                        ||refused.getMessage().contains("saved starts differ from stock proof"),refused.toString());}
                check(Arrays.equals(read(folder,at),lit.bytes()),"unbound source changed");
            }
            for(String mode:List.of("box","component","counter","flag")){
                var invalid=with(lit,"structures",structures(at,corrupt(start,mode)));
                write(folder,invalid);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    try{storage.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid old stronghold admitted "+mode);}
                    catch(UnsupportedOperationException refused){check(refused.getMessage().contains("no exact stock stronghold loader proof"),refused.toString());}
                    check(Arrays.equals(read(folder,at),invalid.bytes()),"invalid old source changed");
                }
            }
            for(var stage:List.of(lit,decorated,without(lit,"retrogen"),without(decorated,"retrogen"))){
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    var read=storage.readForTicket(at,new AtomicBoolean(true),gen,null);FreshStockLighting.Full got;
                    if(read instanceof TicketedStockChunks.SavedRead.Resume resume)got=resume.finish().save(drain(resume)).orElseThrow();
                    else got=((TicketedStockChunks.SavedRead.Loaded)read).body().orElseThrow();
                    check(Arrays.equals(got.document().bytes(),full.bytes())&&Arrays.equals(got.packet().encode(),expectedPacket)
                            &&Arrays.equals(read(folder,at),full.bytes()),"old retained stronghold geometry/light changed");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    var cold=storage.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),full.bytes())&&Arrays.equals(cold.packet().encode(),expectedPacket),"old stronghold cold mismatch");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"old stronghold wrote neighbor");
            }
            System.out.printf("%s: %d native pieces; four exact physical FULLs %d bytes / packet %d; %d retained neighbors%n",
                    at,countPieces,full.bytes().length,expectedPacket.length,halo.size());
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
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        var old=FreshWorldTerrain.withStructures(DIM,SEED,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var out=new ByteArrayOutputStream();int n=0;var kinds=new TreeSet<String>();
        for(int[] data:new int[][]{{-96,-36,1},{87,-72,7},{9,109,2}})
            n+=runCase(surfaces,carvers,facts,assets,source,old,new ChunkPos(data[0],data[1]),data[2],ref,out,kinds);
        if(ref!=null)check(!ref.hasRemaining(),"trailing native stronghold data");
        check(n==355&&out.size()==1217885&&sha(out.toByteArray()).equals(
                "1216c5d06fbdba1bd78b55cc359ed26e3bb296e42d14e6dacda3f9b13032f801"),"pinned native stronghold transcript");
        System.out.printf("%d complete native stronghold pieces, %d distinct kinds %s; %d canonical bytes SHA-256 %s%n",n,kinds.size(),kinds,out.size(),sha(out.toByteArray()));
    }
}
