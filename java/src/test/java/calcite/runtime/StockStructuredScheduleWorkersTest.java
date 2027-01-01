package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.GZIPInputStream;

/** Two overlapping structured fresh ticketed workers, real staged
 * ring and STARTS owners, no new ticket or storage demand. */
public final class StockStructuredScheduleWorkersTest {
    private static ChunkPos A=new ChunkPos(4,0),B=new ChunkPos(5,0);
    private static Set<ChunkPos> ADMITTED=Set.of(A,B);
    private static boolean overlappingRing;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static StockWorldGeneration generator(Path assets)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        String dim="minecraft:overworld";
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",gen));
        var config=new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)1),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(config,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    private static int stages(ChunkPos at){
        var passes=FeatureDependencyPlan.passes(at,1);var terrain=FeatureDependencyPlan.terrainFor(passes);
        var biomes=new HashSet<ChunkPos>();var starts=new HashSet<ChunkPos>();
        for(var p:terrain){
            for(int z=(p.z()-1)>>2;z<=(p.z()+1)>>2;z++)for(int x=(p.x()-1)>>2;x<=(p.x()+1)>>2;x++)
                biomes.add(new ChunkPos(x,z));
            for(int z=(p.z()-8)>>2;z<=(p.z()+8)>>2;z++)for(int x=(p.x()-8)>>2;x<=(p.x()+8)>>2;x++)
                starts.add(new ChunkPos(x,z));
        }
        // Existing stock staged stronghold ring searches remain separate,
        // before the admitted native non-ring schedule.
        return (overlappingRing?1:128)+passes.size()+terrain.size()+biomes.size()+starts.size();
    }
    private static FreshStockLighting.Generated baseline(StockWorldGeneration src,ChunkPos at)throws Exception{
        var c=src.begin(at);while(c.advance()){}
        return FreshStockLighting.finish(at,c.take().orElseThrow(),true,TICKS,0);
    }
    private static byte[] receipt(String name)throws Exception{
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockStructuredScheduleWorkersTest.class.getResourceAsStream(
                "/calcite/world/"+(overlappingRing?"native-ring-overlap-":"native-structured-")+name+".gz")))){return in.readAllBytes();}
    }
    public static void main(String[] args)throws Exception{
        boolean bench=args.length==5&&args[0].equals("bench");
        if(args.length==1&&args[0].equals("ring")){
            overlappingRing=true;A=new ChunkPos(-25,-141);B=new ChunkPos(-24,-141);ADMITTED=Set.of(A,B);
        }else if(args.length!=0&&!bench)throw new IllegalArgumentException("expected no arguments, ring, or bench A|B warm measured output");
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var src=generator(Path.of(path));
        // The generic reference is prepared once per fresh JVM, entirely
        // outside every measured trial, for both actual ticketed routes.
        var expected=Map.of(A,baseline(src,A),B,baseline(src,B));
        byte[] nativeFull=receipt("lit.nbt"),nativePacket=receipt("lit.pkt");
        if(!bench){run(src,expected,nativeFull,nativePacket,null,null);return;}
        String variant=args[1];int warm=Integer.parseInt(args[2]),measured=Integer.parseInt(args[3]);
        if(!Set.of("A","B").contains(variant)||warm<2||measured<3||variant.equals("B")!=Boolean.getBoolean("calcite.referenceSharedStockBiomes"))
            throw new IllegalArgumentException("incompatible comparison options");
        var out=Path.of(args[4]);Files.createDirectories(out);
        var process=ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        var thread=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        if(process==null||thread==null||!thread.isThreadAllocatedMemorySupported())throw new AssertionError("required counters unavailable");
        thread.setThreadAllocatedMemoryEnabled(true);
        System.out.println("variant,phase,trial,wall_ns,process_cpu_ns,all_thread_allocated_bytes,stages,finish,producers,reused,mismatched,direct,leases,entries,references,inflight,a_full_bytes,a_packet_bytes,b_full_bytes,b_packet_bytes,a_full_sha256,a_packet_sha256,b_full_sha256,b_packet_sha256");
        for(int i=-warm;i<measured;i++){
            var result=run(src,expected,nativeFull,nativePacket,process,thread);
            if(i==-warm){Files.write(out.resolve("a-full.nbt"),result.aFull);Files.write(out.resolve("a-packet.bin"),result.aPacket);
                Files.write(out.resolve("b-full.nbt"),result.bFull);Files.write(out.resolve("b-packet.bin"),result.bPacket);}
            var stats=result.stats;
            System.out.printf(Locale.ROOT,"%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%s,%s,%s,%s%n",
                    variant,i<0?"warm":"measured",i,result.wall,result.cpu,result.alloc,result.stages,result.finish,
                    stats==null?0:stats.producers(),stats==null?0:stats.reused(),stats==null?0:stats.mismatched(),stats==null?0:stats.direct(),
                    stats==null?0:stats.leases(),stats==null?0:stats.entries(),stats==null?0:stats.references(),stats==null?0:stats.inFlight(),
                    result.aFull.length,result.aPacket.length,result.bFull.length,result.bPacket.length,sha(result.aFull),sha(result.aPacket),sha(result.bFull),sha(result.bPacket));
        }
    }
    private record Trial(long wall,long cpu,long alloc,int stages,int finish,FreshStockBiomeDependencies.Stats stats,
                         byte[] aFull,byte[] aPacket,byte[] bFull,byte[] bPacket){}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static Trial run(StockWorldGeneration src,Map<ChunkPos,FreshStockLighting.Generated> expected,byte[] nativeFull,byte[] nativePacket,
                             OperatingSystemMXBean process,ThreadMXBean thread)throws Exception{
        var graph=new ChunkDistanceManager();var probe=new Probe();
        var cuts=ConcurrentHashMap.<ChunkPos>newKeySet();var results=new ConcurrentHashMap<ChunkPos,FreshStockLighting.Generated>();
        var published=new CountDownLatch(2);
        Path physical=Files.createTempDirectory("stock-structured-workers-");
        var store=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos p){return Optional.empty();}
            public List<ChunkNbtDocument> neighbors(ChunkPos p){
                check(ADMITTED.contains(p)&&cuts.add(p),"new or repeated source demand "+p);
                probe.first.set(p);return List.of();
            }
            public synchronized Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated body,AtomicBoolean permit)throws IOException{
                check(ADMITTED.contains(p)&&permit.get()&&!results.containsKey(p),"wrong publication "+p);
                try(var region=AnvilRegionFile.open(physical,p.regionX(),p.regionZ(),true)){
                    body.document().writeTo(region,AnvilCompression.DEFLATE,42);
                }
                results.put(p,body);published.countDown();return Optional.of(body.full());
            }
        };
        try{
            try(var workers=Executors.newFixedThreadPool(2);
                var live=new TicketedStockChunks(graph,store,src,workers,true,TICKS,()->0,BOUNDS,p->{},p->{})){
                live.bindGenerationCpuRoom(probe.room);
                probe.live=live;
                for(var at:List.of(A,B))graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));
                while(graph.update()){}
                long a0=thread==null?0:thread.getTotalThreadAllocatedBytes(),p0=process==null?0:process.getProcessCpuTime(),w0=System.nanoTime();
                for(var at:List.of(A,B))check(live.advance(at,true),"missing admitted worker "+at);
                check(probe.firstStages.await(90,TimeUnit.SECONDS),"two real generation stages did not overlap");
                check(published.await(180,TimeUnit.SECONDS),"actual structured FULL absent");
                var cold=new HashMap<ChunkPos,byte[]>();
                for(var at:List.of(A,B)){
                    try(var file=AnvilRegionFile.openReadOnly(physical,at.regionX(),at.regionZ())){
                        cold.put(at,file.read(at).orElseThrow());
                    }
                    live.advance(at,false);
                }
                // Includes actual shared work, Finish, physical publication,
                // cold reads and terminal retirement. Reference recomputation,
                // encoding for comparison, and report generation are outside.
                long wall=System.nanoTime()-w0,cpu=process==null?0:process.getProcessCpuTime()-p0,
                        alloc=thread==null?0:thread.getTotalThreadAllocatedBytes()-a0;
                check(wall>=0&&cpu>=0&&alloc>=0,"invalid measurement counters");
                var fulls=new HashMap<ChunkPos,byte[]>();var packets=new HashMap<ChunkPos,byte[]>();
                for(var at:List.of(A,B)){
                    var made=results.get(at);var old=expected.get(at);var raw=made.document().bytes();var packet=made.full().packet().encode();
                    check(Arrays.equals(raw,old.document().bytes()),"structured FULL differs "+at);
                    check(Arrays.equals(packet,old.full().packet().encode()),"structured packet differs "+at);
                    check(made.entities().equals(old.entities())&&made.pois().equals(old.pois()),"structured sidecars differ "+at);
                    check(Arrays.equals(raw,cold.get(at)),"physical cold "+at);
                    fulls.put(at,raw);packets.put(at,packet);
                }
                check(Arrays.equals(nativeFull,results.get(A).document().bytes())
                        &&Arrays.equals(nativePacket,results.get(A).full().packet().encode()),"actual native structured FULL/packet");
                check(cuts.equals(ADMITTED)&&results.keySet().equals(ADMITTED),"outside admitted centers");
                check(probe.starts.get()==stages(A)+stages(B)&&probe.ends.get()==probe.starts.get(),"missing real staged ring/starts/terrain/decor turns "+probe.starts);
                check(probe.finishes.get()==2&&probe.finished.get()==2,"extra or missing Finish");
                var rings=live.sharedStockRingStats();
                if(Boolean.getBoolean("calcite.referenceSharedStockRings")){
                    if(overlappingRing)check(rings!=null&&rings.producers()==1&&rings.reused()==1&&rings.mismatched()==0,
                            "missing one immutable actual ring receipt "+rings);
                    else check(rings!=null&&rings.producers()==0&&rings.reused()==0,"full-list route acquired shared ring state "+rings);
                    check(rings.leases()==0&&rings.entries()==0&&rings.references()==0&&rings.inFlight()==0,"retained ring dependencies "+rings);
                    if(process==null)System.out.println("actual shared ring dependency receipts "+rings);
                }else check(rings==null,"unexpected shared ring lane");
                var stats=live.sharedStockBiomeStats();
                if(Boolean.getBoolean("calcite.referenceSharedStockBiomes")){
                    check(stats!=null&&stats.producers()>0&&stats.reused()>0,"no actual shared biome receipts "+stats);
                    check(stats.leases()==0&&stats.entries()==0&&stats.references()==0&&stats.inFlight()==0,
                            "retained shared biome dependencies "+stats);
                    if(process==null)System.out.println("actual shared biome dependency receipts "+stats);
                }else check(stats==null,"unexpected enabled shared benchmark lane");
                for(int z=A.z()-32;z<=A.z()+32;z++)for(int x=A.x()-32;x<=A.x()+32;x++){
                    var p=new ChunkPos(x,z);
                    check(graph.ticketsAt(p.pack()).isEmpty()||ADMITTED.contains(p),"new mutable ticket "+p);
                }
                if(process==null)System.out.printf("two actual overlapping structured ticketed workers: %d real generation stages (%d existing ring stages), two Finish; generic raw FULL/packets/sidecars exact, native A raw FULL+packet exact, two physical cold Anvil; only two existing source demands/tickets%n",
                        probe.starts.get(),overlappingRing?2:256);
                return new Trial(wall,cpu,alloc,probe.starts.get(),probe.finishes.get(),stats,fulls.get(A),packets.get(A),fulls.get(B),packets.get(B));
            }
        }finally{try(var files=Files.walk(physical)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static final class Probe {
        final ThreadLocal<ChunkPos> first=new ThreadLocal<>();
        final boolean sharedOverlap=overlappingRing&&Boolean.getBoolean("calcite.referenceSharedStockRings");
        final CountDownLatch firstStages=new CountDownLatch(sharedOverlap?1:2);
        TicketedStockChunks live;
        final AtomicBoolean firstRingProducer=new AtomicBoolean(true);
        final AtomicInteger starts=new AtomicInteger(),ends=new AtomicInteger(),finishes=new AtomicInteger(),finished=new AtomicInteger();
        final GenerationCpuRoom room=new GenerationCpuRoom(
                new GenerationCpuRoom.Meter(()->GenerationCpuRoom.Limit.NONE,()->-1),this::clock,n->{throw new AssertionError("unexpected wait");});
        long clock(){
            var calls=StackWalker.getInstance().walk(s->s.limit(16).toList());
            boolean generation=calls.stream().anyMatch(f->f.getClassName().equals(LiveDecorationJobs.class.getName())&&f.getMethodName().equals("runClaimed"));
            for(var f:calls)if(f.getClassName().equals(GenerationCpuRoom.class.getName())){
                if(f.getMethodName().equals("stageStarted")){
                    if(generation){
                        starts.incrementAndGet();var p=first.get();
                        if(p!=null&&ADMITTED.contains(p)){first.remove();firstStages.countDown();
                            if(sharedOverlap){
                                // The consumer waits without staging or a worker.
                                // Keep the issued real search pending until both
                                // actual cohorts own its dependency (not a second search).
                                if(firstRingProducer.getAndSet(false)){
                                    long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
                                    while(live.sharedStockRingStats().references()<2&&System.nanoTime()<end)
                                        java.util.concurrent.locks.LockSupport.parkNanos(100_000);
                                    check(live.sharedStockRingStats().references()==2,"two real ring leases did not overlap");
                                }
                            }else{
                                try{check(firstStages.await(90,TimeUnit.SECONDS),"generation overlap timeout");}
                                catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                            }
                        }
                    }else finishes.incrementAndGet();
                }else if(f.getMethodName().equals("stageFinished")){
                    if(generation)ends.incrementAndGet();else finished.incrementAndGet();
                }
                break;
            }
            return System.nanoTime();
        }
    }
}
