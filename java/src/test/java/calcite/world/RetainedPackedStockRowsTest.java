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

/** Actual old native scattered starts and the retained light-only physical owner. */
public final class RetainedPackedStockRowsTest {
    private static final String DIM="minecraft:overworld";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();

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
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RetainedPackedStockRowsTest::canonical).toList());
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


    private record Case(int x,int z,long seed,String biome,String id,int rows){}
    private static final List<Case> CASES=List.of(
            new Case(-19,-11,20261110L,"minecraft:desert","minecraft:desert_pyramid",1),
            new Case(15,8,20261110L,"minecraft:jungle","minecraft:jungle_pyramid",7),
            new Case(11,-5,20261110L,"minecraft:beach","minecraft:buried_treasure",33));
    private static final List<String> TYPES=List.of("minecraft:chest","minecraft:trapped_chest","minecraft:barrel","minecraft:dispenser","minecraft:dropper");
    private static CompoundTag row(int cx,int cz,int i){
        var m=new LinkedHashMap<String,Tag>();
        m.put("x",new IntTag((cx<<4)+((i*11+3)&15)));
        m.put("z",new IntTag((cz<<4)+((i*7+5)&15)));
        m.put("y",new IntTag(60+i/16));m.put("keepPacked",new ByteTag((byte)1));
        String kind=TYPES.get(i%5);
        if(i%3==0)m.put("id",new StringTag("DUMMY"));
        else{
            m.put("id",new StringTag(kind));m.put("components",new CompoundTag(Map.of()));
            if(i%3==2&&List.of("minecraft:chest","minecraft:trapped_chest","minecraft:dispenser").contains(kind)){
                m.put("LootTable",new StringTag(kind.equals("minecraft:dispenser")?"minecraft:chests/jungle_temple_dispenser":"minecraft:chests/desert_pyramid"));
                m.put("LootTableSeed",new LongTag(i*-173L+9));
            }else m.put("Items",new ListTag(10,List.of(
                    new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(3+i%5))),
                    new CompoundTag(Map.of("Slot",new ByteTag((byte)5),"id",new StringTag("minecraft:apple"),"count",new IntTag(1))))));
        }
        return new CompoundTag(m);
    }

    private static ListTag corrupt(ListTag valid,String mode){
        var list=new ArrayList<>(valid.elements());var original=(CompoundTag)list.getFirst();var m=new LinkedHashMap<>(original.children());
        switch(mode){
            case "unpacked" -> m.put("keepPacked",new ByteTag((byte)0));
            case "noncanonical_packed" -> m.put("keepPacked",new ByteTag((byte)2));
            case "state" -> m.put("id",new StringTag("minecraft:spawner"));
            case "coordinate" -> m.put("x",new IntTag(((IntTag)m.get("x")).value()+16));
            case "unknown_loot" -> {m.put("id",new StringTag("minecraft:chest"));m.remove("Items");m.put("LootTable",new StringTag("other:unknown"));}
            case "extra" -> m.put("CustomName",new StringTag("not a plain row"));
            case "duplicate" -> list.add(original);
            default -> throw new AssertionError(mode);
        }
        list.set(0,new CompoundTag(m));return new ListTag(10,list);
    }

    private static int runCase(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
            Case spec,ByteBuffer ref,ByteArrayOutputStream out)throws Exception{
        var at=new ChunkPos(spec.x,spec.z);String biome=spec.biome;
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",biome));
        long current=43;while(!LegacyProtoCompletion.initialStockSpawnEmpty(current,at)||current==spec.seed)current++;
        var oldWorld=FreshWorldTerrain.withStructures(DIM,spec.seed,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
        var raw=oldWorld.savedStarts(at).children().get(spec.id);
        check(raw instanceof CompoundTag,"actual native stock start");
        var starts=new CompoundTag(Map.of(spec.id,raw));
        var oldStructures=new CompoundTag(Map.of("starts",starts,"References",new CompoundTag(Map.of(spec.id,new LongArrayTag(new long[]{at.pack()})))));
        var root=Files.createTempDirectory("retained-stock-packed");
        try{
            SavedWorldStartTest.setUp(root);settings(root,spec.seed,biome);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            var rows=new ArrayList<Tag>();
            for(var p:FeatureDependencyPlan.window(at,1)){
                var made=oldWorld.assemble(p);
                if(p.equals(at)){
                    for(int i=spec.rows-1;i>=0;i--){
                        var row=row(spec.x,spec.z,i);rows.add(row);
                        made.terrain().column().setBlock((i*11+3)&15,60+i/16,(i*7+5)&15,SurfaceAssets.state(TYPES.get(i%5)));
                    }
                }
                cols.put(p,new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures()));
            }
            var packed=new ListTag(10,rows);
            var full=FreshStockLighting.finish(at,cols,true,TICKS,0).document();
            full=with(with(with(full,"PostProcessing",new ListTag(0,List.of())),
                    "blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16)))),
                    "structures",oldStructures);
            var lit=litStage(with(full,"block_entities",packed),"light","full");
            var decorated=decoratedStage(with(full,"block_entities",packed),cols.get(at),"initialize_light","full");
            var orderLit=SavedPendingBlockEntity.retainedPackedRows(lit,BOUNDS,false).orElseThrow();
            var orderUnlit=SavedPendingBlockEntity.retainedPackedRows(decorated,BOUNDS,true).orElseThrow();
            compareTag(ref,out,packed,"native packed physical source");
            compareTag(ref,out,orderLit,"native lit_as_saved packed rows");
            compareTag(ref,out,orderUnlit,"native saved_block_entities order");
            check(orderLit.equals(packed),"lit rest remains as read");
            if(spec.rows>1)check(!orderLit.equals(orderUnlit),"native unlit order is not source insertion order");
            var expectLit=with(full,"block_entities",orderLit);
            var expectUnlit=with(full,"block_entities",orderUnlit);
            settings(root,current,biome);
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var p:FeatureDependencyPlan.window(at,8)){
                if(p.equals(at))continue;
                var doc=retainedNeighbor(p,biome);
                if(cols.containsKey(p))doc=retainedTerrain(doc,cols.get(p));
                write(folder,doc);halo.put(p,doc.bytes());
            }
            for(var stage:List.of(lit,decorated,without(lit,"retrogen"),without(decorated,"retrogen"))){
                var expected=stage.status().orElseThrow().equals("minecraft:light")?expectLit:expectUnlit;
                var packet=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    check(storage.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED,"packed row acquired level-34 border");
                    var read=storage.readForTicket(at,new AtomicBoolean(true),gen,null);
                    FreshStockLighting.Full got;
                    if(read instanceof TicketedStockChunks.SavedRead.Resume resume)got=resume.finish().save(drain(resume)).orElseThrow();
                    else got=((TicketedStockChunks.SavedRead.Loaded)read).body().orElseThrow();
                    check(Arrays.equals(got.document().bytes(),expected.bytes())&&Arrays.equals(got.packet().encode(),packet)
                            &&Arrays.equals(read(folder,at),expected.bytes()),"native packed rows changed during physical terminal save");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    var cold=storage.load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),expected.bytes())&&Arrays.equals(cold.packet().encode(),packet),"native packed cold mismatch");
                }
                for(var p:halo.keySet())check(Arrays.equals(read(folder,p),halo.get(p)),"packed source wrote neighbor");
            }
            for(String mode:List.of("unpacked","noncanonical_packed","state","coordinate","unknown_loot","extra","duplicate")){
                var invalid=with(lit,"block_entities",corrupt(packed,mode));
                check(SavedPendingBlockEntity.retainedPackedRows(invalid,BOUNDS,false).isEmpty(),"malformed packed proof "+mode);
                write(folder,invalid);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    try{storage.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid packed source admitted "+mode);}
                    catch(UnsupportedOperationException|IOException refused){/* no save */}
                    check(Arrays.equals(read(folder,at),invalid.bytes()),"invalid packed source changed");
                }
            }
            var features=with(decorated,"status",new StringTag("minecraft:features"));
            check(!LegacyProtoCompletion.structuredDecoratedRetrogenSource(features,-64,24),"new packed feature owner was admitted");
            write(folder,decorated);
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                var permit=new AtomicBoolean(true);
                var read=(TicketedStockChunks.SavedRead.Resume)storage.readForTicket(at,permit,gen,null);
                var complete=drain(read);permit.set(false);
                check(read.finish().save(complete).isEmpty()&&Arrays.equals(read(folder,at),decorated.bytes()),"cancelled packed source changed");
            }
            if(spec.rows>1){
                write(folder,decorated);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    var resume=(TicketedStockChunks.SavedRead.Resume)storage.readForTicket(at,new AtomicBoolean(true),gen,null);
                    var done=drain(resume);var changed=with(decorated,"block_entities",new ListTag(10,rows.reversed()));
                    write(folder,changed);
                    try{resume.finish().save(done);throw new AssertionError("stale packed receipt published");}
                    catch(IOException expected){check(expected.getMessage().contains("physical source changed"),expected.toString());}
                    check(Arrays.equals(read(folder,at),changed.bytes()),"stale packed completion overwrote current source");
                }
            }
            System.out.printf("%s %s: %d packed rows, four physical/cold FULLs; %d/%d bytes and %d unchanged neighbors%n",
                    spec.id,at,spec.rows,expectLit.bytes().length,expectUnlit.bytes().length,halo.size());
            return spec.rows;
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
        if(ref!=null)check(!ref.hasRemaining(),"trailing native packed data");
        check(n==41&&out.size()==15621&&sha(out.toByteArray()).equals(
                "4c6f060953c8e656ec06a5a521b383ebd1954f7a460c443d0216779f3fb03b00"),"pinned native packed transcript");

        System.out.printf("%d packed stock rows; %d canonical native bytes SHA-256 %s%n",n,out.size(),sha(out.toByteArray()));
    }
}
