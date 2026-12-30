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
public final class RetainedDisplayStockRowsTest {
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
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RetainedDisplayStockRowsTest::canonical).toList());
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


    private record Case(int x,int z,long seed,String biome,String id,int group){}
    private record Display(String id,String block,CompoundTag fields){}
    private static final List<Case> CASES=List.of(
            new Case(-19,-11,20261110L,"minecraft:desert","minecraft:desert_pyramid",0),
            new Case(15,8,20261110L,"minecraft:jungle","minecraft:jungle_pyramid",1));
    private static final Set<String> DISPLAY=Set.of("minecraft:comparator","minecraft:decorated_pot","minecraft:lectern",
            "minecraft:chiseled_bookshelf","minecraft:shelf");
    private static CompoundTag compound(String snbt){
        var parsed=CommandSnbtPrefix.read(snbt,0).orElseThrow();
        check(parsed.translation()==null&&parsed.end()==snbt.length(),"invalid canonical fixture");
        return (CompoundTag)parsed.value();
    }
    private static List<Display> fixture(int group)throws Exception{
        var rows=new ArrayList<Display>();
        String[] files=group==0?new String[]{"stock-waxed-sign-pending-26.4.1.tsv","stock-typed-banner-26.4.1.tsv"}
                :new String[]{"stock-typed-pending-26.4.1.tsv"};
        for(String file:files){
            try(var in=new java.io.BufferedReader(new java.io.InputStreamReader(Objects.requireNonNull(
                    RetainedDisplayStockRowsTest.class.getResourceAsStream("/calcite/runtime/"+file)),java.nio.charset.StandardCharsets.UTF_8))){
                for(String line;(line=in.readLine())!=null;){
                    if(line.isEmpty()||line.startsWith("#"))continue;
                    var parts=line.split("\\|",4);String id=parts[0];
                    if(group==1&&!DISPLAY.contains(id))continue;
                    // Those are the already independently witnessed native loaded
                    // fields, not the previous deliberately noncanonical inputs.
                    var fields=compound(parts[3]);
                    if(id.equals("minecraft:comparator")&&((IntTag)fields.children().get("OutputSignal")).value()<0)continue;
                    rows.add(new Display(id,parts[1],fields));
                }
            }
        }
        if(group==1)rows.add(new Display("minecraft:daylight_detector","minecraft:daylight_detector",new CompoundTag(Map.of())));
        rows.add(new Display("DUMMY","minecraft:chest",new CompoundTag(Map.of())));
        return List.copyOf(rows);
    }

    private static CompoundTag row(int cx,int cz,int i,Display data){
        var m=new LinkedHashMap<>(data.fields.children());
        m.put("x",new IntTag((cx<<4)+((i*11+3)&15)));m.put("z",new IntTag((cz<<4)+((i*7+5)&15)));
        m.put("y",new IntTag(48+(i/16)*16));m.put("keepPacked",new ByteTag((byte)1));
        m.put("id",new StringTag(data.id));
        if(!data.id.equals("DUMMY"))m.put("components",new CompoundTag(Map.of()));
        return new CompoundTag(m);
    }

    private static int state(Display data){
        int state=SurfaceAssets.state(data.block);
        if(data.id.equals("minecraft:lectern"))
            state=FeatureFacts.property(state,"has_book",Boolean.toString(data.fields.children().containsKey("Book")));
        else if(data.id.equals("minecraft:chiseled_bookshelf"))
            for(var raw:((ListTag)data.fields.children().get("Items")).elements()){
                int slot=((ByteTag)((CompoundTag)raw).children().get("Slot")).value();
                state=FeatureFacts.property(state,"slot_"+slot+"_occupied","true");
            }
        check(state>=0,"unresolved fixture stock state "+data.block);
        return state;
    }

    private static ListTag corrupt(ListTag valid,String kind,String field,Tag next){
        var rows=new ArrayList<>(valid.elements());
        for(int i=0;i<rows.size();i++){
            var row=(CompoundTag)rows.get(i);var f=new LinkedHashMap<>(row.children());
            if(!new StringTag(kind).equals(f.get("id")))continue;
            if(field.equals("Book")&&!f.containsKey("Book"))continue; // a real occupied lectern
            if(field.equals("Items")&&f.get("Items") instanceof ListTag items&&items.elements().isEmpty())continue;
            if(next==null)f.remove(field);else f.put(field,next);
            if(field.equals("Book"))f.remove("Page");
            rows.set(i,new CompoundTag(f));return new ListTag(10,rows);
        }
        throw new AssertionError("missing refusal target "+kind+"/"+field);
    }

    private static List<ListTag> refusedRows(ListTag packed,int group){
        if(group==0)return List.of(
            corrupt(packed,"minecraft:sign","is_waxed",new ByteTag((byte)0)),
            corrupt(packed,"minecraft:hanging_sign","allow_op_features",new ByteTag((byte)1)),
            corrupt(packed,"minecraft:sign","front_text",new CompoundTag(Map.of("messages",new ListTag(10,List.of(
                    new CompoundTag(Map.of("text",new StringTag("unsafe dynamic"),"click_event",new CompoundTag(Map.of())))))))),
            corrupt(packed,"minecraft:banner","patterns",new ListTag(10,List.of(new CompoundTag(Map.of("pattern",new StringTag("other:missing"),"color",new StringTag("red")))))),
            corrupt(packed,"minecraft:banner","CustomName",new CompoundTag(Map.of("text",new StringTag("not already canonical")))),
            corrupt(packed,"DUMMY","keepPacked",new ByteTag((byte)0)));
        return List.of(
            corrupt(packed,"minecraft:comparator","OutputSignal",new IntTag(-2)),
            corrupt(packed,"minecraft:chiseled_bookshelf","Items",new ListTag(0,List.of())),
            corrupt(packed,"minecraft:lectern","Book",null),
            corrupt(packed,"minecraft:decorated_pot","sherds",new CompoundTag(Map.of("back",new StringTag("minecraft:stone"),"front",new StringTag("minecraft:brick"),"left",new StringTag("minecraft:brick"),"right",new StringTag("minecraft:brick")))),
            corrupt(packed,"minecraft:shelf","align_items_to_bottom",new ByteTag((byte)2)),
            corrupt(packed,"minecraft:daylight_detector","Power",new IntTag(4)));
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
        var root=Files.createTempDirectory("retained-stock-display");
        try{
            SavedWorldStartTest.setUp(root);settings(root,spec.seed,biome);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            var rows=new ArrayList<Tag>();var fixtures=fixture(spec.group);
            compare(ref,out,fixtures.size(),"native stock block count");
            for(var p:FeatureDependencyPlan.window(at,1)){
                var made=oldWorld.assemble(p);
                if(p.equals(at)){
                    for(int i=fixtures.size()-1;i>=0;i--){
                        var data=fixtures.get(i);int state=state(data);
                        compare(ref,out,state,"native stock block state "+data.block);
                        rows.add(row(spec.x,spec.z,i,data));
                        made.terrain().column().setBlock((i*11+3)&15,48+(i/16)*16,(i*7+5)&15,state);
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
            if(fixtures.size()>1)check(!orderLit.equals(orderUnlit),"native unlit order is not source insertion order");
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
            for(var invalidRows:refusedRows(packed,spec.group)){
                var invalid=with(decorated,"block_entities",invalidRows);
                check(SavedPendingBlockEntity.retainedPackedRows(invalid,BOUNDS,true).isEmpty(),"invalid display admitted "+invalidRows);
                write(folder,invalid);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var storage=disk(owner,gen);
                    try{storage.readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid display source admitted");}
                    catch(UnsupportedOperationException|IOException refused){/* no save */}
                    check(Arrays.equals(read(folder,at),invalid.bytes()),"invalid display source changed");
                }
            }
            System.out.printf("%s %s: %d packed rows, four physical/cold FULLs; %d/%d bytes and %d unchanged neighbors%n",
                    spec.id,at,fixtures.size(),expectLit.bytes().length,expectUnlit.bytes().length,halo.size());
            return fixtures.size();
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
        if(ref!=null)check(!ref.hasRemaining(),"trailing native packed display data");
        check(n==69&&out.size()==38852&&sha(out.toByteArray()).equals(
                "c2d919c56f1a822afd4ebf0f7c806453b318a39fd4a93f48d06ad87520462ab4"),"pinned native display transcript");
        System.out.printf("%d packed stock display rows; %d canonical native bytes SHA-256 %s%n",n,out.size(),sha(out.toByteArray()));
    }
}
