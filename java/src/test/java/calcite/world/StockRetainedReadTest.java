package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;

import java.util.zip.GZIPInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Native saved input and ordered section-change stream, without promoting a live chunk. */
public final class StockRetainedReadTest {

    private static StockWorldGeneration source(Path assets,StockWorldGeneration.Structures structures,String biome)throws Exception{
        String dim="minecraft:overworld";
        var source=biome==null?new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)))
                :new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag(biome)));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",generator));
        var settings=new CompoundTag(Map.of("seed",new LongTag(0),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(path);var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var src=source(assets,structures,null);

        var at=new ChunkPos(6,1);var old=new ChunkPos(3,1);
        var dir=Files.createTempDirectory("stock-retained-read-");
        try{
            byte[] original=gzipResource("native-unstructured-lit.nbt.gz");
            check(sha(original).equals("fd7ae083a488a4b317bcb82c1370453d0ecfc84f729875fd48fbcba168d3fd94"),"retained source digest");
            try(var file=AnvilRegionFile.open(dir,0,0,true)){file.write(old,original,AnvilCompression.DEFLATE,42);}
            ChunkNbtDocument loaded;
            try(var f=AnvilRegionFile.openReadOnly(dir,0,0)){loaded=ChunkNbtDocument.read(f.read(old).orElseThrow());}
            var eligible=RetainedStockWhole.read(loaded,new NoiseTerrain.Level(-64,384));
            check(eligible!=null&&eligible.packed.size()==2,"real dungeon chest and spawner");
            var body=new FeatureRegion.Chunk(SavedTerrainColumns.terrain(loaded,new NoiseTerrain.Level(-64,384)));
            eligible.install(body);
            check(body.imposter&&body.retainedWhole&&!body.hasRealBlockEntities()&&body.blockEntities.size()==2
                    &&body.pending.order().size()==2&&body.blocksScheduled.isEmpty()&&body.fluidsScheduled.isEmpty()
                    &&body.post.stream().allMatch(List::isEmpty),"imposter kept pending data but ran marks/ticks or eagerly loaded rows");
            check(!LegacyProtoCompletion.ordinaryStructuredFullDependency(loaded,new SavedChunkFeed.Dimension(-64,24,true)),"unrelated legacy live gate relaxed");
            check(((FreshStockDecoration)src.begin(at,List.of(loaded))).nativeBiomeOrder().isEmpty(),"generic or replay changed");
            refusal(()->src.beginDetachedRetained(old,loaded),"output used as retained exterior");
            refusal(()->source(assets,structures,"minecraft:plains").beginDetachedRetained(at,loaded),"fixed source");
            var rows=(ListTag)loaded.tag().children().get("block_entities");
            var tags=new ArrayList<Tag>(rows.elements());tags.add(tags.getFirst());
            var d=new LinkedHashMap<>(loaded.tag().children());d.put("block_entities",new ListTag(10,tags));
            refusal(()->src.beginDetachedRetained(at,loaded.withTag(new CompoundTag(d))),"duplicate retained position");
            var bad=new LinkedHashMap<>(((CompoundTag)rows.elements().getFirst()).children());bad.put("LootTable",new StringTag("other:loot"));
            tags=new ArrayList<>(rows.elements());tags.set(0,new CompoundTag(bad));d.put("block_entities",new ListTag(10,tags));
            refusal(()->src.beginDetachedRetained(at,loaded.withTag(new CompoundTag(d))),"unverified typed fields");

            var worker=src.beginDetachedRetained(at,loaded);
            var live=worker.body();
            var docdir=Path.of("java/docs/evidence");
            if(!Files.isDirectory(docdir))docdir=Path.of("docs/evidence");
            var trace=Files.readAllLines(docdir.resolve("native-retained-stage-trace.txt")).stream()
                    .filter(line->line.matches("[RTBDSF]\\|.*")).toList();
            var plan=live.nativeBiomeOrder();check(plan.size()==417&&trace.size()==417,"native job count");
            for(int i=0;i<plan.size();i++){
                var j=plan.get(i);String prefix=j.kind().name().substring(0,1)+"|"+j.pos().x()+"|"+j.pos().z();
                check(trace.get(i).equals(prefix)||trace.get(i).startsWith(prefix+"|"),"native dependency order "+i);
            }
            check(worker.take().isEmpty()&&live.take().isEmpty(),"premature untyped or typed finish");
            int steps=0,read=0;
            while(live.hasPendingStage()){
                var j=live.nextNativeBiomeJob();check(worker.advance(),"lost "+j);steps++;
                if(j.kind()==NativeStockBiomeSchedule.Kind.READ){
                    var buf=ByteBuffer.allocate(1536*4).order(ByteOrder.LITTLE_ENDIAN);
                    for(var sec:live.quart(j.pos()))for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)
                        buf.putInt(sec.get(x,y,z));
                    check(sha(buf.array()).equals("690be8dcd88916184866bde3951d3407145004a785bf05bffd6056fe031b6ce1"),"not actual native read quart grid");
                    read++;
                }
            }
            check(read==1&&steps==344&&live.nativeBiomeBlocks()==25&&live.generatedTerrainSteps()==225
                    &&live.take().isEmpty(),"never discard pending effects through generic FINISH");
            var pair=worker.take().orElseThrow();var cols=pair.columns();
            check(pair.retainedPosition().equals(old)&&pair.matchesSource(loaded)&&!pair.matchesSource(loaded.withTag(new CompoundTag(d))),"foreign source matched");
            check(cols.size()==9&&pair.edits().size()==6&&worker.take().isEmpty()&&!worker.advance(),"one-shot retained finish");
            var lines=new ArrayList<String>();
            for(var pass:pair.edits())for(var set:pass.sets())lines.add("E|"+pass.decoration().x()+"|"+pass.decoration().z()+"|"
                    +set.x()+"|"+set.y()+"|"+set.z()+"|"+set.state());
            byte[] effectBytes=(String.join("\n",lines)+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] nativeEdits=gzipResource("retained-stock-section-sets.tsv.gz");
            check(lines.size()==900&&sha(nativeEdits).equals("f8d7631aed25c969c206a348aec51d241527d87f8a2a6691369120a6ad47a1a8")
                    &&Arrays.equals(effectBytes,nativeEdits),"cropped, reordered or deduplicated section effects");
            var unlit=FreshStockLighting.parkManagedGeneratedFull(cols.get(at),0).bytes();
            var got=FreshStockLighting.finish(at,cols,true,SavedChunkTicks.stockOwner(),42);
            var full=got.document().bytes();var pkt=got.full().packet().encode();
            check(Arrays.equals(unlit,read(docdir.resolve("retained-stage-native-unlit.nbt.gz"))),"native pre-light FULL");
            check(Arrays.equals(full,read(docdir.resolve("retained-stage-native-lit.nbt.gz"))),"native lit FULL");
            check(Arrays.equals(pkt,read(docdir.resolve("retained-stage-native-lit.pkt.gz"))),"native packet");
            try(var f=AnvilRegionFile.open(dir,0,0,false)){f.write(at,full,AnvilCompression.DEFLATE,43);}
            try(var f=AnvilRegionFile.openReadOnly(dir,0,0)){
                check(Arrays.equals(f.read(old).orElseThrow(),original)&&Arrays.equals(f.read(at).orElseThrow(),full),
                        "retained neighbour rewritten or cold generated center changed");
            }
            System.out.println("417 native job positions, 344 real advances including 1 READ and 1 imposter TERRAIN; 2 typed dungeon rows and 1536 quarts; 6 decoration batches / 900 exact ordered section writes; unlit 35895 B, lit FULL 50357 B, packet 44324 B all native exact; 2 cold MCA slots, generic and four refusal controls; no live mutation receiver");
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static byte[] gzipResource(String name)throws Exception{
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockRetainedReadTest.class.getResourceAsStream(name)))){return in.readAllBytes();}
    }
    private static byte[] read(Path file)throws Exception{try(var in=new GZIPInputStream(Files.newInputStream(file))){return in.readAllBytes();}}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    @FunctionalInterface interface Attempt{void run()throws Exception;}
    private static void refusal(Attempt attempt,String what)throws Exception{
        try{attempt.run();throw new AssertionError("accepted "+what);}catch(UnsupportedOperationException expected){}
    }
}
