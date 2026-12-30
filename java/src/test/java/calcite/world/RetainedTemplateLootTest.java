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

/** All actual authenticated stock template-authored loot stubs, retained without activation. */
public final class RetainedTemplateLootTest {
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
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(RetainedTemplateLootTest::canonical).toList());
        return tag;
    }
    private static ListTag next(ByteBuffer raw)throws Exception{
        byte[] bytes=new byte[raw.getInt()];raw.get(bytes);
        return (ListTag)NbtCodec.readNetwork(bytes);
    }
    private static String text(CompoundTag row,String key){return ((StringTag)row.children().get(key)).value();}
    private static int integer(CompoundTag row,String key){return ((IntTag)row.children().get(key)).value();}
    private static Map<String,Tag> own(CompoundTag row){
        var out=new LinkedHashMap<>(row.children());
        for(var key:List.of("x","y","z","id","keepPacked","components"))out.remove(key);
        return out;
    }
    private static void same(Tag a,Tag b,String label){
        check(canonical(a).equals(canonical(b)),label);
    }
    private static void compareNative(ListTag manifest,ListTag rows,ListTag light,ListTag unlit,
                                      StockStructureTemplates templates)throws Exception{
        check(manifest.elements().size()==569&&rows.elements().size()==569&&light.elements().size()==569&&unlit.elements().size()==569,
                "bounded complete native template loot source rows");
        var authorized=new TreeMap<String,String>();int pots=0;
        for(int i=0;i<manifest.elements().size();i++){
            var source=(CompoundTag)manifest.elements().get(i);
            var row=(CompoundTag)rows.elements().get(rows.elements().size()-1-i);
            var data=(CompoundTag)source.children().get("authored");var table=text(data,"LootTable");var block=text(source,"block");
            String type=text(source,"type");int state=integer(source,"state");
            check(row.children().get("LootTable").equals(data.children().get("LootTable"))
                    &&row.children().get("id").equals(new StringTag(type))&&FeatureFacts.block(state).equals(block)
                    &&Objects.equals(StockTemplateBlockEntities.typeForStockBlock(FeatureFacts.blockId(state)),type)
                    &&StockTemplateLootStubs.matches(state,table),"native exact authored table/actual stock state");
            var prior=authorized.putIfAbsent(table,block);
            check(prior==null||prior.equals(block),"native table bound to unexpected second block");
            if(prior==null){
                // Independently verify every unique native table/state
                // binding against its actual official Java template entry.
                var template=templates.template(text(source,"template"));
                var pos=((IntArrayTag)source.children().get("pos")).value();
                var sample=template.palettes().get(integer(source,"palette")).stream()
                        .filter(b->b.x()==pos[0]&&b.y()==pos[1]&&b.z()==pos[2]).findFirst().orElseThrow();
                check(sample.state()==state&&sample.data()!=null&&sample.data().children().get("LootTable").equals(data.children().get("LootTable")),
                        "independent verified template table/state witness");
            }
            var input=new LinkedHashMap<>(data.children());
            input.put("LootTableSeed",row.children().get("LootTableSeed"));
            var loaded=BlockEntitySaveOracle.readPendingContainer(type,input);
            check(loaded!=null&&loaded.equals(own(row)),"actual native loaded template loot canonical payload "+i);
            check(row.children().get("keepPacked").equals(new ByteTag((byte)1)),"native packed metadata");
            if(type.equals("minecraft:decorated_pot"))pots++;
        }
        check(authorized.equals(StockTemplateLootStubs.bindings())&&authorized.size()==36&&pots==4,
                "complete native template-authored pair family");
        same(rows,light,"native lit_as_saved exact packed rest");
        check(!rows.equals(unlit),"native decorated pending save order differed");
    }

    private static void physical(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,
                                 ListTag manifest,ListTag packed,ListTag nativeLit,ListTag nativeUnlit)throws Exception{
        var at=new ChunkPos(-19,-11);String biome="minecraft:desert";long seed=20261110L;
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",biome));
        long current=43;while(!LegacyProtoCompletion.initialStockSpawnEmpty(current,at)||current==seed)current++;
        var oldWorld=FreshWorldTerrain.withStructures(DIM,seed,LEVEL,source,surfaces,carvers,assets.assets(),assets.pools());
        var raw=oldWorld.savedStarts(at).children().get("minecraft:desert_pyramid");
        check(raw instanceof CompoundTag,"actual independently proved old native stock start");
        var starts=new CompoundTag(Map.of("minecraft:desert_pyramid",raw));
        var structures=new CompoundTag(Map.of("starts",starts,"References",
                new CompoundTag(Map.of("minecraft:desert_pyramid",new LongArrayTag(new long[]{at.pack()})))));
        var root=Files.createTempDirectory("retained-stock-authored-loot");
        try{
            SavedWorldStartTest.setUp(root);settings(root,seed,biome);
            var folder=root.resolve("dimensions/minecraft/overworld/region");
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var p:FeatureDependencyPlan.window(at,1)){
                var made=oldWorld.assemble(p);
                if(p.equals(at)){
                    for(int i=0;i<manifest.elements().size();i++){
                        var row=(CompoundTag)packed.elements().get(packed.elements().size()-1-i);
                        int state=integer((CompoundTag)manifest.elements().get(i),"state");
                        made.terrain().column().setBlock(integer(row,"x")&15,integer(row,"y"),integer(row,"z")&15,state);
                    }
                }
                cols.put(p,new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures()));
            }
            var full=FreshStockLighting.finish(at,cols,true,TICKS,0).document();
            full=with(with(with(full,"PostProcessing",new ListTag(0,List.of())),"structures",structures),"block_entities",packed);
            var lit=litStage(full,"light","full");
            var decorated=decoratedStage(full,cols.get(at),"initialize_light","full");
            var orderedLit=SavedPendingBlockEntity.retainedPackedRows(lit,BOUNDS,false).orElseThrow();
            var orderedUnlit=SavedPendingBlockEntity.retainedPackedRows(decorated,BOUNDS,true).orElseThrow();
            same(nativeLit,orderedLit,"native entire authored loot LIGHT order");
            same(nativeUnlit,orderedUnlit,"native entire authored loot decorated order");
            var potRows=packed.elements().stream().filter(t->text((CompoundTag)t,"id").equals("minecraft:decorated_pot")).toList();
            check(potRows.size()==4&&!SavedPendingBlockEntity.waiting(with(full,"block_entities",new ListTag(10,potRows))),
                    "new retained pot entered live pending resolver");
            settings(root,current,biome);
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var p:FeatureDependencyPlan.window(at,8)){
                if(p.equals(at))continue;
                var doc=retainedNeighbor(p,biome);
                if(cols.containsKey(p))doc=retainedTerrain(doc,cols.get(p));
                write(folder,doc);halo.put(p,doc.bytes());
            }
            for(var stage:List.of(lit,decorated)){
                var order=stage.status().orElseThrow().equals("minecraft:light")?orderedLit:orderedUnlit;
                var expected=with(full,"block_entities",order);var expectedPacket=SavedChunkFeed.decodeStock(expected,BOUNDS).packet().encode();
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);var disk=disk(owner,gen);
                    check(disk.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED,
                            "authored loot source acquired a level34/live owner");
                    var read=disk.readForTicket(at,new AtomicBoolean(true),gen,null);
                    var got=read instanceof TicketedStockChunks.SavedRead.Resume resume?resume.finish().save(drain(resume)).orElseThrow():
                            ((TicketedStockChunks.SavedRead.Loaded)read).body().orElseThrow();
                    check(Arrays.equals(got.document().bytes(),expected.bytes())&&Arrays.equals(got.packet().encode(),expectedPacket)
                            &&Arrays.equals(read(folder,at),expected.bytes()),"native authored loot physical FULL differs");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                    var cold=disk(owner,gen).load(at).orElseThrow();
                    check(Arrays.equals(cold.document().bytes(),expected.bytes())&&Arrays.equals(cold.packet().encode(),expectedPacket),
                            "native authored loot cold differs");
                }
                for(var row:halo.entrySet())check(Arrays.equals(read(folder,row.getKey()),row.getValue()),"authored loot neighbor changed");
                System.out.printf("%s 569 actual authored loot rows, %d/%d full/packet bytes, 288 physical neighbors untouched%n",
                        stage.status().orElseThrow(),expected.bytes().length,expectedPacket.length);
            }
            // Known named stock tables are not interchangeable between
            // different physical stock blocks, and unknown named rows,
            // even from a supported type, must refuse the whole receipt.
            int normal=-1,pot=-1;
            for(int i=0;i<packed.elements().size();i++){
                var row=(CompoundTag)packed.elements().get(i);String table=text(row,"LootTable");
                if(table.equals("minecraft:chests/abandoned_camp_common_chest"))normal=i;
                if(table.equals("minecraft:pots/trial_chambers/corridor"))pot=i;
            }
            check(normal>=0&&pot>=0,"actual authored corruption controls");
            for(String mode:List.of("secret_wrong_state","barrel_wrong_state","foreign","pot_item","unpacked","duplicate")){
                var rows=new ArrayList<Tag>(packed.elements());int index=mode.equals("pot_item")?pot:normal;
                var old=(CompoundTag)rows.get(index);var fields=new LinkedHashMap<>(old.children());
                switch(mode){
                    case "secret_wrong_state" -> fields.put("LootTable",new StringTag("minecraft:chests/abandoned_camp_secret_chest"));
                    case "barrel_wrong_state" -> fields.put("LootTable",new StringTag("minecraft:barrels/abandoned_camp_barrel"));
                    case "foreign" -> fields.put("LootTable",new StringTag("other:loot"));
                    case "pot_item" -> fields.put("item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))));
                    case "unpacked" -> fields.put("keepPacked",new ByteTag((byte)0));
                    case "duplicate" -> rows.add(old);
                    default -> throw new AssertionError(mode);
                }
                rows.set(index,new CompoundTag(fields));var invalid=with(lit,"block_entities",new ListTag(10,rows));
                check(SavedPendingBlockEntity.retainedPackedRows(invalid,BOUNDS,false).isEmpty(),"invalid authored loot admitted "+mode);
                if(mode.equals("secret_wrong_state")||mode.equals("pot_item")){
                    write(folder,invalid);
                    try(var owner=SavedWorldStart.open(root)){
                        owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                        try{disk(owner,gen).readForTicket(at,new AtomicBoolean(true),gen,null);throw new AssertionError("invalid physical loot admitted");}
                        catch(UnsupportedOperationException|IOException refused){/* no publication */}
                        check(Arrays.equals(read(folder,at),invalid.bytes()),"invalid physical authored loot source changed");
                    }
                }
            }
            write(folder,decorated);
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,assets);
                var storage=disk(owner,gen);var permit=new AtomicBoolean(true);
                var resume=(TicketedStockChunks.SavedRead.Resume)storage.readForTicket(at,permit,gen,null);
                var columns=drain(resume);permit.set(false);
                check(resume.finish().save(columns).isEmpty()&&Arrays.equals(read(folder,at),decorated.bytes()),"withdrawn authored loot persisted");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:keys)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        check(args.length==1,"native authored loot witness required");
        byte[] bytes=Files.readAllBytes(Path.of(args[0]));
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        check(bytes.length==422_808&&digest.equals("bc1595254fff2ff741e1937d27ec610bf8c7d3643db091eeb95a9f24f7e5ff77"),
                "pinned native complete stock authored loot source");
        var raw=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        check(raw.getInt()==1511&&raw.getInt()==0,"native complete authentic template source inventory");
        var manifest=next(raw);var packed=next(raw);var lit=next(raw);var unlit=next(raw);
        check(!raw.hasRemaining(),"native trailing authored loot rows");
        var surfaces=SurfaceAssets.open(Path.of(System.getenv(keys[0])));var carvers=CarverAssets.open(Path.of(System.getenv(keys[1])));
        var facts=Path.of(System.getenv(keys[2]));var verified=VerifiedVanillaBundle.open(Path.of(System.getenv(keys[4])));
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(System.getenv(keys[3])),verified),JigsawPools.openStock(verified),StockStructureTemplates.open(verified));
        compareNative(manifest,packed,lit,unlit,assets.templates());
        physical(surfaces,carvers,facts,assets,manifest,packed,lit,unlit);
        System.out.printf("1511 stock templates, 36 distinct authored bindings, 569 native source rows SHA-256 %s, bytes %d%n",digest,bytes.length);
    }
}
