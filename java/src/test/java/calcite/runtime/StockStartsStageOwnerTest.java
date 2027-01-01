package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;

public final class StockStartsStageOwnerTest {
    private static final String DIM="minecraft:the_nether";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(19,30),C=new ChunkPos(13,-18),
            D=new ChunkPos(-15,-17),EARLY=new ChunkPos(48,96),HOT_WITHDRAW=new ChunkPos(4,-12);
    // Real Calx structures/starts oracle, seed42, Nether fixed nether_wastes, 0..256.
    // Native binary revision 0a957126: compare inner starts network NBT, not claim full save bytes.
    private static final Map<ChunkPos,String> NATIVE=Map.of(
            A,"b1017cc971a5b82ba29d92ce07774f6366414ea09067f497f5904b4d44b545e4",
            B,"6f180746ab7926ee286bd02e216a0707f96f32e9915de24db309c6ec6e6913ba",
            C,"a2c01b7d89c195a63245ac67ad3bf8ee6794ce161d8c1d8643298748fd36bba1");

    public static void main(String[]args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null)StandaloneSkip.missing("stock starts assets");
        Path root=Files.createTempDirectory("starts44");
        try{
            SavedWorldStartTest.setUp(root);var settings=netherSettings(root);
            Path region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            var ticks=SavedChunkTicks.stockOwner();
            // A current EMPTY save is neither a missing slot nor a starts body.
            var empty=ChunkNbtDocument.createFull(EARLY,0);
            var emptyFields=new LinkedHashMap<>(empty.tag().children());
            emptyFields.put("status",new StringTag("minecraft:empty"));
            empty=empty.withTag(new CompoundTag(emptyFields));write(region,empty);
            byte[] earlyBytes=raw(region,EARLY).orElseThrow();
            try(var world=SavedWorldStart.open(root)){
                var gen=world.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                if(gen.seed()!=42)throw new AssertionError("wrong native oracle seed");
                var storage=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                try(var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    var quota=new StartsQuota();level.bindGenerationCpuRoom(quota.room);
                    // Real generation, real UNKNOWN ticket at 44. No FULL/light/POI view is admitted.
                    var bodyA=admit(level,A);
                    quota.check(1,0);quota.used.set(100_000_000L);
                    hash(A,bodyA);checkStage(bodyA);
                    if(raw(region,A).isPresent())throw new AssertionError("fresh starts parked while its holder was live");
                    var known=level.locateStarts(A);if(known.known().isEmpty()||known.read().isPresent())throw new AssertionError("proto not authoritative held starts");
                    expire(level,A);
                    if(!Arrays.equals(raw(region,A).orElseThrow(),bodyA.bytes()))throw new AssertionError("parked document changed");
                    var reopened=admit(level,A);hash(A,reopened);checkStage(reopened);
                    quota.check(1,0); // cold physical read is not a generation job
                    if(!reopened.tag().equals(bodyA.tag()))throw new AssertionError("saved stage semantic reload changed");
                    byte[] savedA=raw(region,A).orElseThrow();
                    expire(level,A);
                    if(!Arrays.equals(raw(region,A).orElseThrow(),savedA))throw new AssertionError("read-only saved stage overwritten");

                    // Fresh accepted output must never replace a newer physical stage.
                    var bodyB=admit(level,B);hash(B,bodyB);checkStage(bodyB);
                    quota.check(2,1); // actual fresh CPU wait preserves sealed native starts
                    var newer=ChunkNbtDocument.createFull(B,0);write(region,newer);
                    byte[] savedNewer=raw(region,B).orElseThrow();
                    expire(level,B);
                    if(!Arrays.equals(raw(region,B).orElseThrow(),savedNewer))throw new AssertionError("starts park overwrote newer full slot");

                    // Withdrawal before the actual worker can run cannot publish a parked body.
                    var gate=new CountDownLatch(1);pool.submit(()->{gate.await();return null;});
                    try{
                        level.requestStructureStarts(D);
                        if(level.structureStarts(D).isPresent())throw new AssertionError("uncompleted starts accepted");
                        expire(level,D);
                    }finally{gate.countDown();}
                    pool.submit(()->{}).get(10,TimeUnit.SECONDS);
                    level.settleBetweenTicks();
                    if(raw(region,D).isPresent())throw new AssertionError("withdrawn starts created a save");
                    quota.check(2,1);

                    // The same existing permit can also expire during the actual room wait.
                    quota.room.ticking(true);quota.hold=true;
                    try{
                        level.requestStructureStarts(HOT_WITHDRAW);
                        if(!quota.entered.await(10,TimeUnit.SECONDS))throw new AssertionError("fresh starts never waited");
                        expire(level,HOT_WITHDRAW);
                    }finally{quota.release.countDown();}
                    pool.submit(()->{}).get(10,TimeUnit.SECONDS);
                    level.settleBetweenTicks();
                    quota.check(2,2);
                    if(raw(region,HOT_WITHDRAW).isPresent())throw new AssertionError("quota-withdrawn starts created a save");

                    // A physically present unsupported earlier stage cannot be relabelled or regenerated.
                    level.requestStructureStarts(EARLY);
                    pool.submit(()->{}).get(10,TimeUnit.SECONDS);
                    if(level.pollStructureStarts(EARLY)||level.structureStarts(EARLY).isPresent())
                        throw new AssertionError("early proto was accepted without generation semantics");
                    expire(level,EARLY);
                    if(!Arrays.equals(raw(region,EARLY).orElseThrow(),earlyBytes))throw new AssertionError("early proto was changed");

                    quota.check(2,2);
                    var bodyC=admit(level,C);hash(C,bodyC);checkStage(bodyC);
                    quota.check(3,2);
                    System.out.println("CAL-3106 STARTS: three measured CPU jobs, two exact 3ms naps (one withdrawn), cold/early/withdrawn reads not jobs");
                    try(var tape=ReplayInputTape.recordStockViewAudit(root.resolve("after-starts.input"))){
                        boolean refused=false;
                        try{level.bindStockReadyAudit(tape,DIM);}catch(IllegalStateException expected){refused=true;}
                        if(!refused)throw new AssertionError("bound diagnostics over unrecorded starts");
                    }
                    // Leave C held to exercise the world shutdown park instead of ticket age.
                }
                try(var tape=ReplayInputTape.recordStockViewAudit(root.resolve("before-starts.input"));
                    var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    level.bindStockReadyAudit(tape,DIM);
                    if(level.requestStructureStarts(D)||level.pollStructureStarts(D)||
                            level.structureStarts(D).isPresent()||level.loadingLevel(D)<=44)
                        throw new AssertionError("unrecorded starts admitted under diagnostics");
                }
            }
            try(var world=SavedWorldStart.open(root)){
                var doc=ChunkNbtDocument.read(raw(region,C).orElseThrow());
                checkStage(doc);hash(C,doc);
                if(raw(region,D).isPresent()||raw(region,HOT_WITHDRAW).isPresent()||!Arrays.equals(raw(region,EARLY).orElseThrow(),earlyBytes))throw new AssertionError("reopen found forbidden write");
            }
            graphEpoch();
            System.out.println("level44 real stock generated starts/native hashes (3), held/evicted/parked/reopened; newer FULL wins CAS, early and withdrawn refused, no FULL promotion");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class StartsQuota {
        final AtomicLong now=new AtomicLong(),used=new AtomicLong();
        final AtomicInteger started=new AtomicInteger(),finished=new AtomicInteger(),naps=new AtomicInteger();
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        volatile boolean hold;
        final GenerationCpuRoom room;
        StartsQuota(){
            room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("fixture",1,used::get),()->-1),
                    this::clock,this::nap);
            room.ticking(true);
        }
        long clock(){
            String caller=StackWalker.getInstance().walk(s->s.skip(1).findFirst().orElseThrow().getMethodName());
            if(caller.equals("stageStarted"))started.incrementAndGet();
            else if(caller.equals("stageFinished")){finished.incrementAndGet();return now.addAndGet(6_000_000L);}
            return now.get();
        }
        void nap(long ns){
            if(ns!=3_000_000L)throw new AssertionError("wrong fresh starts room nap "+ns);
            if(started.get()!=finished.get())throw new AssertionError("nap during CPU stage");
            naps.incrementAndGet();now.addAndGet(ns);room.ticking(false);
            if(hold)try{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new AssertionError("withdrawal timed out");}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new AssertionError(stopped);}
        }
        void check(int cpu,int waits){
            if(started.get()!=cpu||finished.get()!=cpu||naps.get()!=waits||room.waitedNanos()!=waits*3_000_000L)
                throw new AssertionError("CPU stages/nap "+started+"/"+finished+"/"+naps+"/"+room.waitedNanos());
        }
    }
    private static ChunkNbtDocument admit(TicketedStockLevel level,ChunkPos at)throws Exception{
        level.requestStructureStarts(at);
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!level.pollStructureStarts(at)){
            if(System.nanoTime()>=end)throw new AssertionError("starts stage not admitted "+at);
            Thread.sleep(2);
        }
        if(level.loadingLevel(at)!=44||level.available(at)||level.full(at).isPresent()||level.editable(at).isPresent())
            throw new AssertionError("starts stage was treated as FULL");
        return level.structureStarts(at).orElseThrow();
    }
    private static void expire(TicketedStockLevel level,ChunkPos at){
        for(int i=0;i<=Type.UNKNOWN.timeout;i++)level.ageTickets(true);
        if(level.structureStarts(at).isPresent()||level.loadingLevel(at)<=44||level.available(at))
            throw new AssertionError("expired starts holder retained");
    }
    private static void hash(ChunkPos at,ChunkNbtDocument document)throws Exception{
        var structures=(CompoundTag)document.tag().children().get("structures");
        byte[] tags=NbtCodec.writeNetwork((CompoundTag)structures.children().get("starts"));
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(tags));
        if(!NATIVE.get(at).equals(hash))throw new AssertionError("native starts differ at "+at+" "+tags.length+" "+hash);
        System.out.println(at+" "+tags.length+" exact native start bytes "+hash);
    }
    private static void checkStage(ChunkNbtDocument doc){
        var fields=doc.tag().children();
        if(!doc.status().equals(Optional.of("minecraft:structure_starts"))||doc.sections().size()!=16
                ||fields.containsKey("isLightOn")||!((CompoundTag)fields.get("Heightmaps")).children().isEmpty()
                ||((ListTag)fields.get("PostProcessing")).elements().size()!=16||!((ListTag)fields.get("entities")).elements().isEmpty())
            throw new AssertionError("wrong started_data shape");
        var registry=VanillaWorldRegistries.v26_4_1();
        for(int y=0;y<16;y++){
            var section=doc.sections().get(y);
            if(section.y()!=y||section.light(false).isPresent()||section.light(true).isPresent())
                throw new AssertionError("wrong starts section/light");
            if(section.palette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates()).orElseThrow().get(0,0,0)
                    !=registry.blockStates().decode(new StringTag("minecraft:air"))||
                    section.palette(RuntimePalette.Kind.BIOMES,registry.biomes()).orElseThrow().get(0,0,0)
                    !=registry.biomes().decode(new StringTag("minecraft:plains")))
                throw new AssertionError("wrong native starts section defaults");
        }
    }
    private static void graphEpoch(){
        var graph=new ChunkDistanceManager();
        graph.addTicket(A.pack(),new Ticket(Type.UNKNOWN,44));while(graph.update()){}
        var first=graph.startsDemand(A.pack()).orElseThrow();
        graph.addTicket(A.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
        if(!graph.startsDemand(A.pack()).orElseThrow().equals(first)||graph.borderDemand(A.pack()).isEmpty())
            throw new AssertionError("stronger demand lost starts identity");
        graph.removeTicket(A.pack(),Type.PREGEN,34);graph.removeTicket(A.pack(),Type.UNKNOWN,44);while(graph.update()){}
        if(graph.startsDemand(A.pack()).isPresent())throw new AssertionError("withdrawn stage demand retained");
        graph.addTicket(A.pack(),new Ticket(Type.UNKNOWN,44));while(graph.update()){}
        if(graph.startsDemand(A.pack()).orElseThrow().equals(first))throw new AssertionError("old starts epoch reused");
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
