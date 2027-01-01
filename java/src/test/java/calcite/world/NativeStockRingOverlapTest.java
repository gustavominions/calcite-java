package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native cold structured STARTS/TERRAIN/DECORATE owner and
 * full native stronghold chunk with its actual ring wait, wire packet, and physical cold reopen. */
public final class NativeStockRingOverlapTest {
    private static final ChunkPos AT=new ChunkPos(-25,-141);
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static String hash(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static byte[] receipt(String name)throws Exception{
        try(var in=new GZIPInputStream(Objects.requireNonNull(NativeStockRingOverlapTest.class.getResourceAsStream("native-ring-overlap-"+name+".gz")))){
            return in.readAllBytes();
        }
    }
    static StockWorldGeneration source(Path assets,boolean fixed)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        String dim="minecraft:overworld";
        var src=fixed?new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains"))):
                new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",src));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",generator));
        var config=new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)1),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(config,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    private static List<CompoundTag> tags(List<StructureStarts.Start> starts){
        var out=new ArrayList<CompoundTag>();
        for(var s:starts){var f=new HashMap<>(s.tag().children());f.put("id",new StringTag(s.id()));out.add(new CompoundTag(f));}
        return List.copyOf(out);
    }
    private static String line(NativeStockBiomeSchedule.Job j){
        if(j.kind()==NativeStockBiomeSchedule.Kind.RING)return "R|"+j.ringIndex()+"|"+j.pos().x()+"|"+j.pos().z();
        String k=switch(j.kind()){case STARTS->"S";case BIOMES->"B";case TERRAIN->"T";case DECORATE->"D";case FINISH->"F";default->throw new AssertionError();};
        return k+"|"+j.pos().x()+"|"+j.pos().z();
    }
    private static byte[] quartBytes(List<RuntimePalette> row){
        var bytes=ByteBuffer.allocate(1536*4).order(ByteOrder.LITTLE_ENDIAN);
        check(row.size()==24,"native quart row height");
        for(var sec:row)for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)bytes.putInt(sec.get(x,y,z));
        return bytes.array();
    }
    private static void cold(ChunkPos pos,byte[] raw,Path dir)throws Exception{
        try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),true)){
            file.write(pos,raw,AnvilCompression.DEFLATE,42);
        }
        try(var f=AnvilRegionFile.openReadOnly(dir,pos.regionX(),pos.regionZ())){
            check(Arrays.equals(raw,f.read(pos).orElseThrow()),"cold exact structured FULL "+pos);
        }
    }
    private static void orderDifferences(Tag a,Tag b,String path,Set<String> out){
        if(a instanceof CompoundTag x&&b instanceof CompoundTag y){
            if(!List.copyOf(x.children().keySet()).equals(List.copyOf(y.children().keySet())))out.add(path);
            for(var key:x.children().keySet())orderDifferences(x.children().get(key),y.children().get(key),path+"/"+key,out);
        }else if(a instanceof ListTag x&&b instanceof ListTag y){
            for(int i=0;i<x.elements().size();i++)orderDifferences(x.elements().get(i),y.elements().get(i),path+"/"+i,out);
        }
    }
    private static void refuse(Runnable action,String why){
        try{action.run();throw new AssertionError(why);}
        catch(IllegalStateException expected){}
    }
    private static void guards(Path assets)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var defs=StructureAssets.open(assets.resolve("structures.gz"),bundle);
        var src=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var p=new StructurePlacements(defs,"minecraft:overworld",42,src);
        var entry=p.concentricSets().getFirst();
        var stages=p.prepareStockRingStages();
        check(stages!=null&&stages.count()==128,"actual stock ring plan");
        var block=new ChunkPos(AT.x()>>2,AT.z()>>2);
        stages.claimScheduled();
        refuse(()->stages.enterBlock(block),"unresolved overlapping STARTS admitted");
        refuse(()->p.ringPositions(entry),"partial list exposed outside block");
        // Existing independently recorded native ordered ring coordinate, now
        // evaluated out of order without changing the search's forked RNG.
        stages.advance(1);
        check(stages.resolved(1).equals(new ChunkPos(107,48)),"native independently resolved ring 1");
        refuse(()->stages.enterBlock(block),"unrelated search released waiting STARTS");
        stages.advance(0);
        stages.enterBlock(block);
        try{
            check(p.canStart(entry,AT.x(),AT.z()),"actual positive ring membership");
            refuse(()->p.ringPositions(entry),"partial list exposed during STARTS");
            refuse(()->p.canStart(entry,AT.x()+64,AT.z()),"partial ring outside admitted STARTS envelope");
        }finally{stages.leaveBlock();}
        refuse(()->stages.advance(0),"completed ring reused");
        refuse(()->stages.resolved(2),"unresolved ring read");
        refuse(()->p.ringPositions(entry),"partial whole-list fallback");
        check(!stages.belongsTo(new StructurePlacements(defs,"minecraft:overworld",42,src)),"foreign ring owner");
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var root=Path.of(path);guards(root);var src=source(root,false);
        check(((FreshStockDecoration)src.begin(AT)).nativeBiomeOrder().isEmpty(),"generic/replay owner changed");
        check(((FreshStockDecoration)source(root,true).beginOrdinaryFresh(AT)).nativeBiomeOrder().isEmpty(),"fixed source scheduled");
        check(((FreshStockDecoration)src.beginOrdinaryFresh(new ChunkPos(10_000,10_000))).nativeBiomeOrder().isEmpty(),"far non-overlap fallback changed");
        var live=(FreshStockDecoration)src.beginOrdinaryFresh(AT);
        live.stageCpuRings(); // production worker must not drain unrelated rings
        var fullPlan=live.nativeBiomeOrder();
        check(fullPlan.getFirst().kind()==NativeStockBiomeSchedule.Kind.RING,"urgent overlapping ring missing");
        try{live.scheduledRingResult(0);throw new AssertionError("unresolved ring receipt");}
        catch(IllegalStateException expected){}
        var real=fullPlan.stream().filter(j->j.kind()!=NativeStockBiomeSchedule.Kind.FINISH).toList();
        var terrain=List.copyOf(FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(AT,1)));
        var release=NativeStockBiomeSchedule.pureHaloRelease(fullPlan,terrain);
        List<String> trace;
        try(var in=Objects.requireNonNull(NativeStockRingOverlapTest.class.getResourceAsStream("native-ring-overlap-trace.txt"))){
            trace=new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().filter(s->s.matches("[SBTDFR]\\|.*")).toList();
        }
        check(fullPlan.size()==410&&trace.size()==fullPlan.size()&&real.size()==409,"native structured schedule size");
        for(int i=0;i<fullPlan.size();i++){
            String prefix=line(fullPlan.get(i));var s=trace.get(i);
            check(s.equals(prefix)||fullPlan.get(i).kind()==NativeStockBiomeSchedule.Kind.BIOMES&&s.startsWith(prefix+"|"),"native job order "+i);
        }
        byte[] startsBytes=receipt("starts.bin");
        check(hash(startsBytes).equals("4a6c35f7bd0d6b66505ecc1ebf6edef29ffca9bea4e94ef28f919d81445ce699"),"native start receipt");
        var starts=ByteBuffer.wrap(startsBytes).order(ByteOrder.LITTLE_ENDIAN);
        var independent=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld")).resolver(new ClimateRouter("minecraft:overworld",42));
        int steps=0,positive=0,pieces=0,startRows=0,retainedRows=0,biomeBlocks=0,rings=0;
        try{live.scheduledStartRows(NativeStockBiomeSchedule.startBlocks(fullPlan).getFirst());throw new AssertionError("early starts receipt");}
        catch(IllegalStateException expected){}
        while(live.hasPendingStage()){
            var j=live.nextNativeBiomeJob();check(j.equals(real.get(steps)),"real phase cursor");
            check((j.kind()==NativeStockBiomeSchedule.Kind.DECORATE)==Objects.equals(live.nextDecoration(),j.pos()),"wrong mutable job claim");
            check(live.advance(),"native stage missing");
            if(j.kind()==NativeStockBiomeSchedule.Kind.RING){
                check(j.ringIndex()==0&&j.pos().equals(new ChunkPos(-20,-141))&&live.scheduledRingResult(0).equals(AT),
                        "actual native overlapping ring result");
                rings++;
            }else if(j.kind()==NativeStockBiomeSchedule.Kind.STARTS){
                check(starts.getInt()==j.pos().x()&&starts.getInt()==j.pos().z(),"native start block coordinate");
                for(var row:live.scheduledStartRows(j.pos())){
                    int n=starts.getInt();var expected=new ArrayList<CompoundTag>(n);
                    for(int i=0;i<n;i++){
                        byte[] b=new byte[starts.getInt()];starts.get(b);
                        expected.add((CompoundTag)NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS).tag());
                    }
                    check(tags(row).equals(expected),"actual native start row "+j.pos()+"/"+startRows);
                    startRows++;positive+=row.size();for(var s:row)pieces+=s.pieces().size();
                }
            }else if(j.kind()==NativeStockBiomeSchedule.Kind.BIOMES){
                var expected=independent.quartBlock4x4(j.pos(),-64,384).orElseThrow();
                var bytes=new ByteArrayOutputStream();
                for(int i=0;i<16;i++){
                    var row=quartBytes(expected.get(i));bytes.write(row);
                    var pos=new ChunkPos((j.pos().x()<<2)+(i&3),(j.pos().z()<<2)+(i>>2));
                    if(!release.getOrDefault(steps,List.of()).contains(pos)){
                        check(Arrays.equals(row,quartBytes(live.quart(pos))),"actual retained structured biome "+pos);
                        retainedRows++;
                    }
                }
                check(trace.get(steps).equals(line(j)+"|"+hash(bytes.toByteArray())),"native biome block");
                biomeBlocks++;
            }
            steps++;
            if(live.hasPendingStage())check(live.take().isEmpty(),"premature column publication");
        }
        check(!starts.hasRemaining()&&startRows==1024&&positive==12&&pieces>60&&steps==409&&rings==1
                &&live.nativeStartBlocks()==64&&live.generatedTerrainSteps()==225&&live.nativeBiomeBlocks()==25
                &&biomeBlocks==25&&live.retainedNativeBiomeRows()==225,"incomplete structured native owner");
        for(int i=1;i<128;i++){
            try{live.scheduledRingResult(i);throw new AssertionError("unrelated background ring published "+i);}
            catch(IllegalStateException expected){}
        }
        var columns=live.take().orElseThrow();check(columns.size()==9&&live.retainedNativeBiomeRows()==0&&!live.advance(),"terminal cut");
        var center=columns.get(AT);
        var fields=center.structures().children();
        check(((CompoundTag)fields.get("starts")).children().containsKey("minecraft:stronghold")
                &&((CompoundTag)fields.get("References")).children().containsKey("minecraft:stronghold"),"actual positive center");
        var actual=FreshStockLighting.finish(AT,columns,true,SavedChunkTicks.WORLDGEN,0);
        byte[] nativeFull=receipt("lit.nbt"),nativePacket=receipt("lit.pkt");
        check(hash(nativeFull).equals("fe827eafd93ab1f8278f8f9272eca4edf6b51f5e42d8c3b9ef01b04f51bea22f")
                &&hash(nativePacket).equals("9ef4bc5a4abc39d7553762693911038e8f4a8b15f139593029fb7d86652709c2"),"native final receipts");
        var nativeRoot=ChunkNbtDocument.read(nativeFull).tag();var actualRoot=actual.document().tag();
        check(nativeRoot.equals(actualRoot)&&nativeFull.length==actual.document().bytes().length,"native structured FULL values changed");
        var order=new TreeSet<String>();orderDifferences(nativeRoot,actualRoot,"",order);
        check(order.isEmpty()&&Arrays.equals(nativeFull,actual.document().bytes()),"native structured FULL byte order differs "+order);
        check(center.nativeStructuredFullOrder(),"actual generated structured provenance");
        // A caller-reconstructed column with the same data is not an
        // issued fresh structured serializer receipt. Its earlier raw
        // representation and packet are intentionally unchanged.
        var rebuilt=new LinkedHashMap<>(columns);
        rebuilt.put(AT,new FreshStockDecoration.Column(center.terrain(),center.ticks(),center.structures(),
                center.blockEntities(),center.entities(),center.pois()));
        check(!rebuilt.get(AT).nativeStructuredFullOrder(),"reconstructed column acquired provenance");
        var historical=FreshStockLighting.finish(AT,rebuilt,true,SavedChunkTicks.WORLDGEN,0);
        check(hash(historical.document().bytes()).equals("1ab147f29925af263d0388a8ac9167a470a7a68151456dc759eccb0d8cd2ad0b")
                &&historical.document().tag().equals(actualRoot)&&Arrays.equals(nativePacket,historical.full().packet().encode()),
                "nonordinary reconstructed FULL changed");
        check(Arrays.equals(nativePacket,actual.full().packet().encode()),"native light/packet changed");
        check(actual.entities().isEmpty()&&actual.pois().isEmpty()&&center.blockEntities().isEmpty(),"unexpected sidecars");
        var generic=(FreshStockDecoration)src.begin(AT);while(generic.advance()){}
        var priorColumns=generic.take().orElseThrow();
        check(priorColumns.get(AT).nativeStructuredFullOrder(),"ordinary generic stock provenance absent");
        var old=FreshStockLighting.finish(AT,priorColumns,true,SavedChunkTicks.WORLDGEN,0);
        check(Arrays.equals(old.document().bytes(),nativeFull)&&Arrays.equals(old.full().packet().encode(),nativePacket),
                "prior ordinary structured FULL/packet changed");
        Path disk=Files.createTempDirectory("native-ring-overlap-cold-");
        try{
            cold(AT,actual.document().bytes(),Files.createDirectory(disk.resolve("actual")));
            cold(AT,nativeFull,Files.createDirectory(disk.resolve("native")));
        }finally{try(var walk=Files.walk(disk)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.printf("native ring overlap 410 planned / %d real jobs, one actual RING, 64 real STARTS / %d exact rows / %d positives / %d pieces, %d biome blocks / %d retained rows verified, 225 TERRAIN, 94 DECORATE, native raw FULL %d and exact packet %d, generic raw native exact, reconstructed historical raw exact, two cold physical rows; fixed/far/replay fallback and 127 unrelated rings unresolved%n",
                steps,startRows,positive,pieces,biomeBlocks,retainedRows,nativeFull.length,nativePacket.length);
        System.out.println("zero native FULL key-order differences; native/Java raw "+hash(actual.document().bytes())
                +"; historical reconstructed "+hash(historical.document().bytes()));
    }
}
