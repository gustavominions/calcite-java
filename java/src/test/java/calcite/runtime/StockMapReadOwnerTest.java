package calcite.runtime;

import calcite.game.BlockPos;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class StockMapReadOwnerTest {
    private static final String DIM="minecraft:the_nether",TARGET="minecraft:bastion_remnant";
    private static final BlockPos FROM=new BlockPos(415,64,415);
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(-15,-17),
            KNOWN=new ChunkPos(-5,12),C=new ChunkPos(-21,47),OTHER=new ChunkPos(13,-18);
    private static final List<ChunkPos> ORDER=List.of(A,B,C);
    private static final ChunkPos P1=new ChunkPos(200,200),P2=new ChunkPos(205,205),P3=new ChunkPos(210,210);
    // Native structure starts, seed42 fixed Nether, oracle 0a957126.
    private static final Map<ChunkPos,String> HASH=Map.of(
            A,"b1017cc971a5b82ba29d92ce07774f6366414ea09067f497f5904b4d44b545e4",
            B,"cc4b4342638b3a8e029845bf5fb00c21258c2d8158f53a4ebd8944d94d629b4a",
            KNOWN,"bc479bde38410a79172088cdd18660b8b7186aafa61830a7b5b235d5267bb3ca",
            C,"1daef45810b018efc3c271d47715377d920096c2341a5659511f4b0de4135ac3");
    public static void main(String[]args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null)StandaloneSkip.missing("stock map reads assets");
        Path root=Files.createTempDirectory("map-reads44");
        try{
            SavedWorldStartTest.setUp(root);var settings=netherSettings(root);
            Path region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            var ticks=SavedChunkTicks.stockOwner();
            try(var world=SavedWorldStart.open(root)){
                var gen=world.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var storage=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                // Two actual saved starts-only rows produce Saved.Load; the third
                // already-known later saved row is not in the ordered read list.
                for(var at:List.of(A,B,KNOWN)){
                    var doc=gen.freshLocateStarts(at).orElseThrow();hash(at,doc);
                    if(at.equals(KNOWN)){var f=new LinkedHashMap<>(doc.tag().children());f.put("status",new StringTag("minecraft:structure_references"));doc=doc.withTag(new CompoundTag(f));}
                    write(region,doc);
                }
                for(var center:List.of(P1,P2,P3))for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                    var at=new ChunkPos(center.x()+x,center.z()+z);
                    var doc=ChunkNbtDocument.createFull(at,0);
                    var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                    write(region,doc.withTag(new CompoundTag(fields)));
                }
                byte[] saved1=raw(region,P1).orElseThrow(),saved2=raw(region,P2).orElseThrow();
                var a=raw(region,A).orElseThrow();var b=raw(region,B).orElseThrow();var k=raw(region,KNOWN).orElseThrow();
                try(var scans=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    var gateFull=new CountDownLatch(1);chunks.submit(()->{gateFull.await(10,TimeUnit.SECONDS);return null;});
                    if(!level.holdPregen(P1)||!level.holdPregen(P2)||!level.holdPregen(P3))throw new AssertionError("real existing holders");
                    level.settleBetweenTicks();
                    if(!level.startWork(P1,true)||!level.startWork(P2,true)||level.inFlight()!=level.flightLimit())
                        throw new AssertionError("map phase not under actual flight pressure");
                    try(var phase=level.submitMapReads(TARGET,FROM,scans).orElseThrow()){
                        if(level.submitMapReads(TARGET,FROM,scans).isPresent())throw new AssertionError("second map phase admitted");
                        await(()->{phase.poll();return phase.selection().isPresent();});
                        var selection=phase.selection().orElseThrow();
                        if(!selection.reads().equals(ORDER)||!selection.found().equals(C)||
                                !selection.scans().stream().map(LocateSearchTape.Scan::column).toList().equals(List.of(A,B,KNOWN)))
                            throw new AssertionError("source ring order changed "+selection);
                        if(level.loadingLevel(A)!=44||level.loadingLevel(B)<=44||level.loadingLevel(C)<=44)
                            throw new AssertionError("look map read bypassed sequential owner");
                        try{
                            if(phase.poll()||!phase.receipts().isEmpty()||level.hasWork(P3)||level.available(P1)||level.available(P2))
                                throw new AssertionError("map managed pass bypassed pending actual flight work");
                        }finally{gateFull.countDown();}
                        // Both real worker futures must be consumed by the map owner,
                        // without any ordinary advance/tick admitting a new center.
                        await(()->{phase.poll();return phase.receipts().size()==1;});
                        if(!level.available(P1)&&!level.available(P2)||level.hasWork(P3)||level.available(P3))
                            throw new AssertionError("map read did not retire actual existing flight work");
                        if(!Arrays.equals(saved1,raw(region,P1).orElseThrow())||!Arrays.equals(saved2,raw(region,P2).orElseThrow()))
                            throw new AssertionError("map managed pass changed saved FULL docs");
                        hash(A,level.structureStarts(A).orElseThrow());
                        // Another actual owner admission learns B before its turn. Even
                        // after ordinary ticket expiry/park, starts_known must skip it.
                        level.requestStructureStarts(B);
                        await(()->level.pollStructureStarts(B));hash(B,level.structureStarts(B).orElseThrow());
                        for(int i=0;i<2;i++)level.ageTickets(true);
                        if(level.loadingLevel(B)<=44)throw new AssertionError("extra read ticket retained");
                        await(phase::poll);
                        var receipts=phase.receipts();
                        if(!receipts.equals(List.of(
                                new TicketedStockLevel.MapReadReceipt(A,TicketedStockLevel.MapReadOutcome.ACCEPTED_STAGE),
                                new TicketedStockLevel.MapReadReceipt(B,TicketedStockLevel.MapReadOutcome.ALREADY_KNOWN),
                                new TicketedStockLevel.MapReadReceipt(C,TicketedStockLevel.MapReadOutcome.ACCEPTED_STAGE))))
                            throw new AssertionError("wrong actual cut order "+receipts);
                        hash(C,level.structureStarts(C).orElseThrow());
                        if(raw(region,C).isPresent()||level.available(C)||level.editable(C).isPresent())
                            throw new AssertionError("map read generated FULL or parked before withdrawal");
                        for(int i=0;i<2;i++)level.ageTickets(true);
                        hash(C,ChunkNbtDocument.read(raw(region,C).orElseThrow()));
                    }finally{gateFull.countDown();}
                    // A worker result from an earlier holder/cache epoch is refused.
                    var gate=new CountDownLatch(1);scans.submit(()->{gate.await();return null;});
                    try(var stale=level.submitMapReads(TARGET,FROM,scans).orElseThrow()){
                        try{level.requestStructureStarts(OTHER);await(()->level.pollStructureStarts(OTHER));}
                        finally{gate.countDown();}
                        scans.submit(()->{}).get(20,TimeUnit.SECONDS);
                        boolean refused=false;
                        try{stale.poll();}catch(IOException expected){refused=expected.getMessage().contains("stale");}
                        if(!refused||!stale.receipts().isEmpty())throw new AssertionError("stale selection accepted");
                    }
                    if(!Arrays.equals(a,raw(region,A).orElseThrow())||!Arrays.equals(b,raw(region,B).orElseThrow())||
                            !Arrays.equals(k,raw(region,KNOWN).orElseThrow()))throw new AssertionError("saved starts overwritten");
                }
                // A later physical FULL with the actual target keys is already
                // known to the next map worker: no read ticket for C and no rewrite.
                var targetDoc=ChunkNbtDocument.read(raw(region,C).orElseThrow());
                var full=ChunkNbtDocument.createFull(C,0);var fullFields=new LinkedHashMap<>(full.tag().children());
                fullFields.put("structures",targetDoc.tag().children().get("structures"));write(region,full.withTag(new CompoundTag(fullFields)));
                byte[] newer=raw(region,C).orElseThrow();
                try(var scans=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var phase=level.submitMapReads(TARGET,FROM,scans).orElseThrow()){
                    await(phase::poll);
                    if(!phase.selection().orElseThrow().reads().equals(List.of(A,B))||
                            !phase.selection().orElseThrow().found().equals(C)||level.loadingLevel(C)<=44||
                            level.available(C)||!Arrays.equals(newer,raw(region,C).orElseThrow()))
                        throw new AssertionError("known FULL did not take priority");
                }
                // Make a present earlier unimplemented stage. Refuse, don't generate
                // a replacement or silently drop this required ordered read.
                var old=ChunkNbtDocument.read(raw(region,A).orElseThrow());var fields=new LinkedHashMap<>(old.tag().children());
                fields.put("status",new StringTag("minecraft:empty"));write(region,old.withTag(new CompoundTag(fields)));
                byte[] early=raw(region,A).orElseThrow();
                try(var scans=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var phase=level.submitMapReads(TARGET,FROM,scans).orElseThrow()){
                    scans.submit(()->{}).get(20,TimeUnit.SECONDS);
                    boolean refused=false;try{phase.poll();}catch(IOException expected){refused=true;}
                    if(!refused||!phase.receipts().isEmpty()||level.loadingLevel(A)<=44||!Arrays.equals(early,raw(region,A).orElseThrow()))
                        throw new AssertionError("unsupported saved row became generation");
                }
            }
            System.out.println("actual map read cut: 3 ordered source candidates, 2 real admissions + 1 known skip after expiry, 4 native start witnesses, saved rows immutable, stale/early refused");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    @FunctionalInterface private interface Condition{boolean ready()throws Exception;}
    private static void await(Condition test)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!test.ready()){if(System.nanoTime()>=end)throw new AssertionError("pending map read timed out");Thread.sleep(2);}
    }
    private static void hash(ChunkPos at,ChunkNbtDocument doc)throws Exception{
        var root=(CompoundTag)doc.tag().children().get("structures");
        byte[] bytes=NbtCodec.writeNetwork((CompoundTag)root.children().get("starts"));
        var got=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!got.equals(HASH.get(at)))throw new AssertionError("native starts differ "+at+" "+got);
        System.out.println(at+" "+bytes.length+" native starts "+got);
    }
    private static CompoundTag netherSettings(Path root)throws IOException{
        Path p=root.resolve("data/minecraft/world_gen_settings.dat");CompoundTag meta;
        try(var in=new GZIPInputStream(Files.newInputStream(p))){meta=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();}
        var data=new LinkedHashMap<>(((CompoundTag)meta.children().get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:nether"),
                "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:nether_wastes"))))))));
        data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)1));
        var settings=new CompoundTag(data);var f=new LinkedHashMap<>(meta.children());f.put("data",settings);
        try(var out=new GZIPOutputStream(Files.newOutputStream(p))){out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(f))));}
        return settings;
    }
    private static void write(Path region,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){doc.writeTo(file,AnvilCompression.DEFLATE,17);}
    }
    private static Optional<byte[]> raw(Path region,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return f.read(at);}
        catch(NoSuchFileException absent){return Optional.empty();}
    }
}
