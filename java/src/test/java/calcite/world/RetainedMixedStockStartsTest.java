package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.world.RetainedStockScatteredTest.*;

/** One real native start chunk holds two independent families; a nearby
 * real mineshaft contributes a second ordered native key. Carry the mixed
 * source through the ordinary terminal retained storage owner. */
public final class RetainedMixedStockStartsTest {
    private static final String DIM="minecraft:overworld",BIOME="minecraft:jungle";
    private static final long OLD=20261110L;
    private static final ChunkPos CENTER=new ChunkPos(-10,-27),OTHER=new ChunkPos(-12,-29);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private static final String MINE="minecraft:mineshaft",PYRAMID="minecraft:jungle_pyramid";

    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null)StandaloneSkip.missing("verified stock play assets");
        Path dir=Path.of(env);var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var surface=SurfaceAssets.open(dir.resolve("surface.json.gz"));var carver=CarverAssets.open(dir.resolve("carvers.json.gz"));
        var facts=dir.resolve("features.gz");
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(dir.resolve("structures.json.gz"),bundle),JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",BIOME));
        var old=FreshWorldTerrain.withStructures(DIM,OLD,LEVEL,source,surface,carver,assets.assets(),assets.pools());
        long current=43;while(!LegacyProtoCompletion.initialStockSpawnEmpty(current,CENTER))current++;
        var fresh=FreshWorldTerrain.withStructures(DIM,current,LEVEL,source,surface,carver,assets.assets(),assets.pools());
        var raw=args.length==1?Files.readAllBytes(Path.of(args[0])):null;
        if(raw!=null)check(sha(raw).equals("a3da5bf3af367a1d5985c139e0ae9fa2cf75e6e284de1f8d981dc88771872607"),"wrong native mixed start transcript");
        var nativeRows=raw==null?null:ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        var transcript=new ByteArrayOutputStream();int count=1,pieces=0;
        Path root=Files.createTempDirectory("retained-mixed-starts");
        try{
            SavedWorldStartTest.setUp(root);settings(root,OLD,BIOME);
            Path folder=root.resolve("dimensions/minecraft/overworld/region");SavedTemplateGeometry geometry;
            try(var owner=SavedWorldStart.open(root)){geometry=new SavedTemplateGeometry(assets.assets(),owner.dataPacks(),root.resolve("generated"));}
            var slots=new LinkedHashMap<ChunkPos,CompoundTag>();
            for(var pos:FeatureDependencyPlan.window(CENTER,8))slots.put(pos,EMPTY);
            for(var at:List.of(CENTER,OTHER)){
                var names=at.equals(CENTER)?List.of(PYRAMID,MINE):List.of(MINE);
                var actual=old.savedStarts(at);
                check(actual.children().keySet().equals(Set.copyOf(names)),"actual old native natural starts at "+at);
                compare(nativeRows,transcript,names.size(),"slot start count");
                var numbered=new LinkedHashMap<String,Tag>();
                for(var id:names){
                    var fields=new LinkedHashMap<>(((CompoundTag)actual.children().get(id)).children());
                    fields.put("references",new IntTag(count++));
                    numbered.put(id,new CompoundTag(fields));
                }
                var probe=ChunkNbtDocument.createStructureStarts(at,-4,24,new CompoundTag(Map.of("starts",new CompoundTag(numbered),"References",EMPTY)));
                var canonical=SavedTemplateStarts.reload(probe,geometry,OptionalLong.of(OLD));
                var starts=(CompoundTag)((CompoundTag)canonical.tag().children().get("structures")).children().get("starts");
                slots.put(at,starts);
                for(var id:names){
                    compareTag(nativeRows,transcript,new StringTag(id),"native start family");
                    var tag=(CompoundTag)starts.children().get(id);
                    compareTag(nativeRows,transcript,tag,"actual native mixed loaded start");
                    pieces+=((ListTag)tag.children().get("Children")).elements().size();
                }
            }
            var retained=fresh.retainedSavedJigsawView(CENTER,slots,geometry,assets.templates(),FeatureFacts.open(facts),true);
            var proof=retained.proof();var structures=proof.structures();var refs=(CompoundTag)structures.children().get("References");
            check(proof.terminalPositive()&&!proof.adapted()&&pieces==312,"native NONE mixed old geometry");
            compare(nativeRows,transcript,refs.children().size(),"native mixed reference count");
            for(var row:refs.children().entrySet()){
                compareTag(nativeRows,transcript,new StringTag(row.getKey()),"native registry order");
                long[] keys=((LongArrayTag)row.getValue()).value();
                compare(nativeRows,transcript,keys.length,"native key count");
                for(long key:keys){compare(nativeRows,transcript,(int)key,"native ref x");compare(nativeRows,transcript,(int)(key>>32),"native ref z");}
            }
            compare(nativeRows,transcript,0,"native NONE adaptation");
            if(nativeRows!=null)check(!nativeRows.hasRemaining(),"trailing native data");
            check(transcript.size()==35191&&sha(transcript.toByteArray()).equals("0388d21a109be83c37ceffd17912360ee0cff6a1e170d3f57a8bd69159074a3a"),"wrong native canonical mixed start transcript");
            check(Arrays.equals(((LongArrayTag)refs.children().get(MINE)).value(),new long[]{OTHER.pack(),CENTER.pack()})
                    &&Arrays.equals(((LongArrayTag)refs.children().get(PYRAMID)).value(),new long[]{CENTER.pack()}),
                    "actual two ordered same-family keys and another family");
            check(!fresh.structureProof(CENTER).structures().equals(structures),"current seed alone cannot authorize retained mixture");
            // Old settled terrain is not a request to place structures again.
            var cols=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var at:FeatureDependencyPlan.window(CENTER,1)){
                var made=old.assemble(at);
                cols.put(at,new FreshStockDecoration.Column(made.terrain(),new SavedChunkTicks.Queues(List.of(),List.of()),made.structures()));
            }
            var full=FreshStockLighting.finish(CENTER,cols,true,TICKS,0).document();
            full=with(with(with(full,"PostProcessing",new ListTag(0,List.of())),"blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16)))),"structures",structures);
            settings(root,current,BIOME);
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var at:FeatureDependencyPlan.window(CENTER,8)){
                if(at.equals(CENTER))continue;
                var doc=retainedNeighbor(at,BIOME);
                if(cols.containsKey(at))doc=retainedTerrain(doc,cols.get(at));
                if(at.equals(OTHER))doc=with(doc,"structures",new CompoundTag(Map.of("starts",slots.get(at),"References",old.savedStructures(at).children().get("References"))));
                write(folder,doc);halo.put(at,doc.bytes());
            }
            byte[] packet=SavedChunkFeed.decodeStock(full,BOUNDS).packet().encode();
            var lit=litStage(full,"light","full");var decorated=decoratedStage(full,cols.get(CENTER),"initialize_light","full");
            // Alter one same-family reference's order but leave actual bodies intact.
            var reversed=new LinkedHashMap<>(refs.children());reversed.put(MINE,new LongArrayTag(new long[]{CENTER.pack(),OTHER.pack()}));
            var bad=with(lit,"structures",new CompoundTag(Map.of("starts",slots.get(CENTER),"References",new CompoundTag(reversed))));
            write(folder,bad);
            try(var owner=SavedWorldStart.open(root)){
                owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);var storage=disk(owner,gen);
                try{storage.readForTicket(CENTER,new AtomicBoolean(true),gen,null);throw new AssertionError("ordered mixed refs accepted reversed");}
                catch(UnsupportedOperationException expected){}
                check(Arrays.equals(read(folder,CENTER),bad.bytes()),"bad mixed refs changed source");
            }
            for(var stage:List.of(lit,decorated,without(lit,"retrogen"),without(decorated,"retrogen"))){
                write(folder,stage);
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);var storage=disk(owner,gen);
                    var read=storage.readForTicket(CENTER,new AtomicBoolean(true),gen,null);FreshStockLighting.Full got;
                    if(read instanceof TicketedStockChunks.SavedRead.Resume resume)got=resume.finish().save(drain(resume)).orElseThrow();
                    else got=((TicketedStockChunks.SavedRead.Loaded)read).body().orElseThrow();
                    check(Arrays.equals(got.document().bytes(),full.bytes())&&Arrays.equals(got.packet().encode(),packet),"mixed old FULL body changed");
                }
                try(var owner=SavedWorldStart.open(root)){
                    owner.bindSavedStructureAssets(assets.assets());var gen=owner.stockGeneration(DIM,surface,carver,facts,assets);
                    var got=disk(owner,gen).load(CENTER).orElseThrow();
                    check(Arrays.equals(got.document().bytes(),full.bytes())&&Arrays.equals(got.packet().encode(),packet),"cold mixed owner changed");
                }
                for(var entry:halo.entrySet())check(Arrays.equals(read(folder,entry.getKey()),entry.getValue()),"mixed proof changed physical neighbor");
            }
            System.out.printf("mixed native old retained: %d real pieces, %d canonical bytes sha256 %s; four exact cold FULLs %d bytes / packet %d; %d physical neighbors%n",
                    pieces,transcript.size(),sha(transcript.toByteArray()),full.bytes().length,packet.length,halo.size());
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
