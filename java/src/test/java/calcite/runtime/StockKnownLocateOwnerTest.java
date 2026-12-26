package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class StockKnownLocateOwnerTest {
    private static final String DIM="minecraft:the_nether",FORT="minecraft:fortress";
    // Native random seed 42/nether_complexes sector witness; the nearer start
    // is in the last edge sector of the middle x column in vanilla order.
    private static final ChunkPos CENTER=new ChunkPos(0,0),CLOSE=new ChunkPos(19,30);
    private static final List<ChunkPos> EARLIER=List.of(new ChunkPos(-15,-17),new ChunkPos(-5,12),
            new ChunkPos(-21,47),new ChunkPos(13,-18));
    private static final BlockPos FROM=new BlockPos(415,64,415);
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("starts",new CompoundTag(Map.of())));
    private static final ChunkPos START_STAGE=new ChunkPos(48,96),MISSING=new ChunkPos(49,96),DROPPED=new ChunkPos(50,96),
            NONCOMPOUND=new ChunkPos(51,96),HELD=new ChunkPos(52,96),ABSENT_TAG=new ChunkPos(53,96);
    public static void main(String[] args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null)StandaloneSkip.missing("stock locate worldgen assets");
        Path root=Files.createTempDirectory("stock-known-locate");
        try{
            SavedWorldStartTest.setUp(root);
            Path settingsPath=root.resolve("data/minecraft/world_gen_settings.dat");
            CompoundTag meta;
            try(var in=new GZIPInputStream(Files.newInputStream(settingsPath))){meta=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();}
            var data=new LinkedHashMap<>(((CompoundTag)meta.children().get("data")).children());
            var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
            dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                    "type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:nether"),
                    "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:nether_wastes"))))))));
            data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)1));
            var settings=new CompoundTag(data);
            var file=new LinkedHashMap<>(meta.children());file.put("data",settings);
            try(var out=new GZIPOutputStream(Files.newOutputStream(settingsPath))){out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(file))));}
            Path region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            save(region,CENTER,"structure_references",EMPTY,false);
            save(region,CLOSE,"structure_references",start(CLOSE,false),false);
            for(var c:EARLIER)save(region,c,"structure_references",EMPTY,false);
            save(region,START_STAGE,"structure_starts",start(START_STAGE,false),false);
            save(region,DROPPED,"structure_references",start(DROPPED,true),false);
            save(region,NONCOMPOUND,"structure_references",new CompoundTag(Map.of("starts",new CompoundTag(Map.of(FORT,new IntTag(8))))),false);
            save(region,ABSENT_TAG,"structure_references",new CompoundTag(Map.of()),false);
            save(region,HELD,"full",start(HELD,false),true);
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            try(var world=SavedWorldStart.open(root)){
                var gen=world.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var ticks=SavedChunkTicks.stockOwner();
                var storage=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                try(var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    var before=images(region);
                    var first=level.knownLocate(FORT,FROM).orElseThrow();
                    eq(first.answer().at().orElseThrow(),new BlockPos(304,0,480));
                    eq(first.answer().structure(),FORT);
                    eq(first.answer().scans().stream().map(LocateSearchTape.Scan::column).toList(),List.of(CENTER,CLOSE));
                    eq(first.reads().scans().stream().map(LocateSearchTape.Scan::column).toList(),EARLIER);
                    eq(first.reads().reads(),List.of());
                    Path recording=root.resolve("proof.input");
                    try(var tape=ReplayInputTape.record(recording)){
                        tape.tick(500);
                        tape.locateCame(LocateSearchTape.Stage.ASKED,1,Optional.of(first.answer()));
                        tape.tick(550);
                        tape.locateCame(LocateSearchTape.Stage.READS,0,Optional.of(first.reads()));
                    }
                    try(var tape=ReplayInputTape.replay(recording)){
                        tape.replayTicks((ms,input)->{
                            if(ms==500){
                                eq(input.locateCame(LocateSearchTape.Stage.ASKED,1,Optional.empty()),Optional.of(first.answer()));
                                eq(input.locateCame(LocateSearchTape.Stage.READS,0,Optional.empty()),Optional.empty());
                            }else eq(input.locateCame(LocateSearchTape.Stage.READS,0,Optional.empty()),Optional.of(first.reads()));
                        });
                        eq(tape.differences(),0L);
                    }
                    if(level.knownLocate("minecraft:bastion_remnant",FROM).isPresent())throw new AssertionError("unknown search admitted");
                    eq(level.locateStarts(CLOSE).known(),Optional.of(Set.of(FORT)));
                    eq(level.locateStarts(CLOSE).read().orElseThrow().structures().orElseThrow(),start(CLOSE,false));
                    eq(level.locateStarts(CENTER).known(),Optional.of(Set.of()));
                    var proto=level.locateStarts(START_STAGE);
                    eq(proto.known(),Optional.empty());eq(proto.read().orElseThrow().structures(),Optional.empty());
                    eq(level.locateStarts(MISSING),StockLocateStarts.unknown(MISSING));
                    eq(level.locateStarts(DROPPED).known(),Optional.of(Set.of(FORT)));
                    eq(level.locateStarts(NONCOMPOUND).known(),Optional.of(Set.of()));
                    eq(level.locateStarts(ABSENT_TAG).known(),Optional.empty());
                    if(level.available(CLOSE)||level.editable(CLOSE).isPresent()||level.loadingLevel(CLOSE)<=33)
                        throw new AssertionError("locate promoted a ticket");
                    unchanged(before,images(region));
                    // Actual cached-only command adapter refuses raw saved candidates before
                    // any owner accepted them. It does not read disk to answer a command.
                    var zeros=new calcite.game.Vec3(0,0,0);
                    var position=new calcite.game.Vec3(FROM.x(),FROM.y(),FROM.z());
                    var motion=new calcite.game.AuthoritativeMovement.Snapshot(
                            new calcite.game.AuthoritativeMovement.Physics(position,zeros,false,false,false,false,null,false),
                            new calcite.game.AuthoritativeMovement.Angles(0,0),calcite.game.AuthoritativeMovement.Profile.SURVIVAL,
                            position,position,zeros,0,0,0,false,0,true,false);
                    var player=new PreparedCohortService.Player(new UUID(819,1),"fixture",17,DIM,motion);
                    try(var adapter=StockLiveLocate.open(level,1,null).orElseThrow()){
                        eq(adapter.command("locate structure fortress",4,player),Optional.empty());
                        eq(adapter.afterPeers().reads(),List.of());
                    }
                    try(var liveDisabled=ReplayInputTape.record(root.resolve("disabled-live.input"))){
                        eq(StockLiveLocate.open(level,1,liveDisabled),Optional.empty());
                    }
                    // Two late requests, out-of-order readiness, an immediate request
                    // during the next cut, then stop with an unanswered request.
                    Path phases=root.resolve("phase.input");
                    try(var tape=ReplayInputTape.record(phases);var phase=new StockLocatePhase(tape,Map.of(1,level))){
                        tape.tick(600);phaseTurn(level,phase,600,false);
                        tape.tick(650);phaseTurn(level,phase,650,false);
                        tape.tick(700);phaseTurn(level,phase,700,false);
                        tape.tick(750);phaseTurn(level,phase,750,false);
                        eq(phase.waiting(),new StockLocatePhase.Waiting(1,0));
                    }
                    var stages=CalciteInputLog.decode(Files.readAllBytes(phases)).records().stream()
                            .filter(r->r.tag()==ReplayInputTape.LOCATED).map(r->{
                                var b=r.body();return (b[0]&255)+":"+(b[1]&255);
                            }).toList();
                    eq(stages,List.of("0:1","0:1","1:1","0:1","2:1","1:0","2:0","2:0","0:1"));
                    unchanged(before,images(region));
                    // Direct receipt checks, and an inconsistent observed answer must
                    // not become a cached claim or a successful phase.
                    var pending=level.prepareLocate(FORT,FROM).orElseThrow();
                    pending.admit();
                    reject(pending::admit);reject(pending::acceptedReads);
                    pending.acceptedAnswer();pending.acceptedReads();reject(pending::acceptedReads);
                    Path bad=root.resolve("bad-phase.input");
                    var exact=level.knownLocate(FORT,FROM).orElseThrow().answer();
                    var wrong=new LocateSearchTape.Found(Optional.of(new BlockPos(999,0,999)),exact.chunk(),exact.structure(),
                            exact.biome(),exact.invalid(),exact.placed(),exact.stoppedAt(),exact.missing(),exact.problems(),
                            exact.nanos(),exact.logged(),exact.reads(),exact.scans());
                    try(var tape=ReplayInputTape.record(bad)){
                        tape.locateCame(LocateSearchTape.Stage.ASKED,1,Optional.of(wrong));
                    }
                    try(var tape=ReplayInputTape.replay(bad);var phase=new StockLocatePhase(tape,Map.of(1,level))){
                        try{phase.ask(1,FORT,FROM,false);throw new AssertionError("wrong recorded answer");}
                        catch(calcite.wire.ProtocolException expected){reject(phase::waiting);}
                    }
                    try(var adapter=StockLiveLocate.open(level,1,null).orElseThrow()){
                        eq(adapter.command("locate structure fortress",1,player),Optional.empty());
                        var located=adapter.command("locate structure fortress",2,player).orElseThrow();
                        eq(located.found().at().orElseThrow(),new BlockPos(304,0,480));
                        eq(adapter.afterPeers().reads(),List.of(1L));
                        eq(adapter.afterPeers().reads(),List.of());
                    }
                    // Pending proof becomes stale when the real level publishes a new FULL
                    // holder. It cannot subsequently record an answer.
                    try(var tape=ReplayInputTape.live();var phase=new StockLocatePhase(tape,Map.of(1,level))){
                        eq(phase.ask(1,FORT,FROM,false).orElseThrow().immediate(),Optional.empty());
                        if(!CompletableFuture.supplyAsync(()->{
                            try{phase.waiting();return false;}catch(IllegalStateException expected){return true;}
                        }).get(5,TimeUnit.SECONDS))throw new AssertionError("foreign locate phase access");
                    level.restoreTickets(List.of(new TicketSavedData.Restored(HELD,new Ticket(Type.PREGEN,33))));
                    level.startWork(HELD,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(HELD,false);
                    if(!level.available(HELD))throw new AssertionError("fixture held not full");
                        boolean stale=false;
                        try{phase.advance((stage,id)->true);}catch(IllegalStateException wanted){stale=true;}
                        if(!stale)throw new AssertionError("stale pending locate accepted");
                    }
                    var held=level.locateStarts(HELD);eq(held.known(),Optional.of(Set.of(FORT)));eq(held.read(),Optional.empty());
                    CompletableFuture<Boolean> wrongThread=CompletableFuture.supplyAsync(()->{
                        try{level.locateStarts(CLOSE);return false;}catch(IllegalStateException wanted){return true;}catch(IOException unwanted){throw new UncheckedIOException(unwanted);}
                    });if(!wrongThread.get(5,TimeUnit.SECONDS))throw new AssertionError("foreign owner read allowed");
                }
            }
            // Reopen the original world as a fresh level owner with no prior locate cache.
            // The recorded queue order, not any live eligibility, drives stage acceptance.
            try(var replayWorld=SavedWorldStart.open(root)){
                var gen=replayWorld.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var ticks=SavedChunkTicks.stockOwner();
                var storage=replayWorld.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                try(var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var tape=ReplayInputTape.replay(root.resolve("phase.input"));
                    var phase=new StockLocatePhase(tape,Map.of(1,level))){
                    tape.replayTicks((ms,input)->phaseTurn(level,phase,ms,true));
                    eq(phase.waiting(),new StockLocatePhase.Waiting(1,0));
                    eq(tape.differences(),0L);
                }
            }
            // Detached positive-only scan reads the same genuine unheld Anvil starts;
            // owner cache changes invalidate the second in-flight proof before admission.
            Path detachedLog=root.resolve("detached-scan.input");
            var unchangedImages=images(region);
            try(var scanWorld=SavedWorldStart.open(root)){
                var gen=scanWorld.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var ticks=SavedChunkTicks.stockOwner();
                var storage=scanWorld.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                try(var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var tape=ReplayInputTape.record(detachedLog);
                    var phase=new StockLocatePhase(tape,Map.of(1,level))){
                    var permit=new CountDownLatch(1);pool.submit(()->{permit.await();return null;});
                    tape.tick(800);
                    long first=phase.submitSavedScan(1,FORT,FROM,pool).orElseThrow();
                    long stale=phase.submitSavedScan(1,FORT,FROM,pool).orElseThrow();
                    try{
                        eq(phase.pollSavedScan(first,true),new StockLocatePhase.ScanPoll(false,Optional.empty()));
                        if(level.available(CLOSE))throw new AssertionError("scan acquired live holder");
                    }finally{permit.countDown();}
                    var answer=awaitScan(phase,first).accepted().orElseThrow().immediate().orElseThrow();
                    eq(answer.at().orElseThrow(),new BlockPos(304,0,480));
                    eq(answer.scans().stream().map(LocateSearchTape.Scan::column).toList(),List.of(CENTER,CLOSE));
                    eq(awaitScan(phase,stale).accepted(),Optional.empty());
                    tape.tick(850);
                    eq(phase.advance((stage,id)->true).reads(),List.of(1L));
                    long unknown=phase.submitSavedScan(1,"minecraft:bastion_remnant",FROM,pool).orElseThrow();
                    eq(awaitScan(phase,unknown).accepted(),Optional.empty());
                    if(level.available(CLOSE)||level.editable(CLOSE).isPresent()||level.loadingLevel(CLOSE)<=33)
                        throw new AssertionError("detached scan promoted a ticket");
                }
            }
            // Reopen physical world storage and replay the same two accepted stage inputs
            // against a fresh real worker proof, not a captured structure answer.
            try(var scanWorld=SavedWorldStart.open(root)){
                var gen=scanWorld.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var ticks=SavedChunkTicks.stockOwner();
                var storage=scanWorld.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                try(var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var tape=ReplayInputTape.replay(detachedLog);var phase=new StockLocatePhase(tape,Map.of(1,level))){
                    tape.replayTicks((ms,in)->{
                        if(ms==800){
                            long token=phase.submitSavedScan(1,FORT,FROM,pool).orElseThrow();
                            eq(awaitScan(phase,token).accepted().orElseThrow().immediate().orElseThrow().at(),Optional.of(new BlockPos(304,0,480)));
                        }else eq(phase.advance((stage,id)->{throw new AssertionError("polled recorded readiness");}).reads(),List.of(1L));
                    });
                    eq(tape.differences(),0L);
                }
            }
            // Holder changes also invalidate a detached proof, while a saturated
            // phase refuses extra work and close cancels queued requests.
            try(var scanWorld=SavedWorldStart.open(root)){
                var gen=scanWorld.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var ticks=SavedChunkTicks.stockOwner();var storage=scanWorld.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                try(var pool=Executors.newSingleThreadExecutor();var scanPool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var tape=ReplayInputTape.live()){
                    try(var phase=new StockLocatePhase(tape,Map.of(1,level))){
                        var permit=new CountDownLatch(1);scanPool.submit(()->{permit.await();return null;});
                        long token=phase.submitSavedScan(1,FORT,FROM,scanPool).orElseThrow();
                        try{
                            level.restoreTickets(List.of(new TicketSavedData.Restored(HELD,new Ticket(Type.PREGEN,33))));
                            level.startWork(HELD,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(HELD,false);
                            if(!level.available(HELD))throw new AssertionError("holder generation did not change");
                        }finally{permit.countDown();}
                        eq(awaitScan(phase,token).accepted(),Optional.empty());
                    }
                    var permit=new CountDownLatch(1);scanPool.submit(()->{permit.await();return null;});
                    try{
                        try(var phase=new StockLocatePhase(tape,Map.of(1,level))){
                            eq(phase.submitSavedScan(1,"minecraft:stronghold",FROM,scanPool),OptionalLong.empty());
                            for(int i=0;i<8;i++)if(phase.submitSavedScan(1,FORT,FROM,scanPool).isEmpty())throw new AssertionError("premature scan cap");
                            eq(phase.submitSavedScan(1,FORT,FROM,scanPool),OptionalLong.empty());
                        }
                    }finally{permit.countDown();}
                    scanPool.submit(()->{}).get(10,TimeUnit.SECONDS);
                }
            }
            unchanged(unchangedImages,images(region));
            var detachedRecords=CalciteInputLog.decode(Files.readAllBytes(detachedLog)).records();
            eq(detachedRecords.stream().filter(r->r.tag()==ReplayInputTape.LOCATED).count(),2L);
            System.out.println("detached Anvil locate: nonblocking worker, six exact ordered scans, two accepted stage receipts; stale cache/holder, unknown and scan cap refused; no scan writes or candidate promotion");
            System.out.println("real Anvil known locate: 6 ordered scans; 9 phase records/4 ticks, cache, out-of-order and stopped replay; stale/mismatch/reuse refused; no reads/tickets/writes");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static StockLocatePhase.ScanPoll awaitScan(StockLocatePhase phase,long token)throws IOException{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(true){
            var polled=phase.pollSavedScan(token,true);if(polled.ready())return polled;
            if(System.nanoTime()>=end)throw new IOException("detached locate scan did not complete");
            try{Thread.sleep(2);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        }
    }
    private static void phaseTurn(TicketedStockLevel level,StockLocatePhase phase,long ms,boolean replay)throws IOException{
        StockLocatePhase.Ready eligibility=(stage,id)->{
            if(replay)throw new AssertionError("replay polled live locate readiness");
            return switch((int)ms){
                case 600 -> stage==LocateSearchTape.Stage.ANSWERED&&id==2;
                case 650 -> stage==LocateSearchTape.Stage.READS&&id==3||stage==LocateSearchTape.Stage.ANSWERED&&id==1;
                case 700 -> true;
                default -> false;
            };
        };
        if(ms==600){
            eq(phase.ask(1,FORT,FROM,replay).orElseThrow().immediate(),Optional.empty());
            eq(phase.ask(1,FORT,FROM,replay).orElseThrow().immediate(),Optional.empty());
            eq(phase.waiting(),new StockLocatePhase.Waiting(2,0));
            var turn=phase.advance(eligibility);
            eq(turn.reads(),List.of());eq(turn.answered().stream().map(StockLocatePhase.Answer::request).toList(),List.of(2L));
            eq(phase.waiting(),new StockLocatePhase.Waiting(1,1));
            eq(level.locateStarts(CLOSE).read(),Optional.empty());
            if(level.locateStarts(EARLIER.getFirst()).read().isEmpty())throw new AssertionError("reads accepted with answer");
        }else if(ms==650){
            var ask=phase.ask(1,FORT,FROM,!replay).orElseThrow();
            eq(ask.request(),3L);eq(ask.immediate().orElseThrow().scans(),List.of());
            eq(phase.waiting(),new StockLocatePhase.Waiting(1,2));
            var turn=phase.advance(eligibility);
            eq(turn.reads(),List.of(3L));eq(turn.answered().stream().map(StockLocatePhase.Answer::request).toList(),List.of(1L));
            eq(phase.waiting(),new StockLocatePhase.Waiting(0,2));
            eq(level.locateStarts(EARLIER.getFirst()).read(),Optional.empty());
        }else if(ms==700){
            var turn=phase.advance(eligibility);
            eq(turn.reads(),List.of(2L,1L));eq(turn.answered(),List.of());
            eq(phase.waiting(),new StockLocatePhase.Waiting(0,0));
            var proof=level.knownLocate(FORT,FROM).orElseThrow();
            eq(proof.answer().scans(),List.of());eq(proof.reads().scans(),List.of());
        }else if(ms==750){
            eq(phase.ask(1,FORT,FROM,replay).orElseThrow().immediate(),Optional.empty());
        }else throw new AssertionError("unexpected locate tick "+ms);
    }
    private static CompoundTag start(ChunkPos p,boolean dropped){
        var piece=new CompoundTag(Map.of("id",new StringTag("minecraft:nebcr"),
                "BB",new IntArrayTag(new int[]{p.x()*16,32,p.z()*16,p.x()*16+5,48,p.z()*16+5}),
                "O",new IntTag(0),"GD",new IntTag(0)));
        var body=new CompoundTag(Map.of("ChunkX",new IntTag(p.x()),"ChunkZ",new IntTag(p.z()),"references",new IntTag(3),
                "Children",new ListTag(10,dropped?List.of():List.of(piece))));
        return new CompoundTag(Map.of("starts",new CompoundTag(Map.of(FORT,body))));
    }
    private static void save(Path folder,ChunkPos p,String status,CompoundTag structures,boolean lit)throws Exception{
        var chunk=ChunkNbtDocument.createFull(p,0);var fields=new LinkedHashMap<>(chunk.tag().children());
        fields.put("status",new StringTag("minecraft:"+status));fields.put("structures",structures);
        if(lit)fields.put("isLightOn",new ByteTag((byte)1));
        try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),false)){
            chunk.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,17);
        }
    }
    private static Map<String,byte[]> images(Path region)throws IOException{
        var out=new TreeMap<String,byte[]>();try(var files=Files.list(region)){for(var f:files.toList())out.put(f.getFileName().toString(),Files.readAllBytes(f));}return out;
    }
    private static void unchanged(Map<String,byte[]> a,Map<String,byte[]> b){eq(a.keySet(),b.keySet());for(var k:a.keySet())if(!Arrays.equals(a.get(k),b.get(k)))throw new AssertionError("mutated "+k);}
    private static void reject(Runnable action){try{action.run();throw new AssertionError("expected rejection");}catch(IllegalStateException wanted){}}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError("expected "+expected+", got "+actual);}
}
