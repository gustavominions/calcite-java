package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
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
        if(args.length==1&&args[0].equals("ring")){
            overlappingRing=true;A=new ChunkPos(-25,-141);B=new ChunkPos(-24,-141);ADMITTED=Set.of(A,B);
        }else if(args.length!=0)throw new IllegalArgumentException("expected no arguments or ring");
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var src=generator(Path.of(path));
        var expected=Map.of(A,baseline(src,A),B,baseline(src,B));
        byte[] nativeFull=receipt("lit.nbt"),nativePacket=receipt("lit.pkt");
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
                for(var at:List.of(A,B))graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));
                while(graph.update()){}
                for(var at:List.of(A,B))check(live.advance(at,true),"missing admitted worker "+at);
                check(probe.firstStages.await(90,TimeUnit.SECONDS),"two real generation stages did not overlap");
                check(published.await(180,TimeUnit.SECONDS),"actual structured FULL absent");
                for(var at:List.of(A,B)){
                    var made=results.get(at);var old=expected.get(at);
                    check(Arrays.equals(made.document().bytes(),old.document().bytes()),"structured FULL differs "+at);
                    check(Arrays.equals(made.full().packet().encode(),old.full().packet().encode()),"structured packet differs "+at);
                    check(made.entities().equals(old.entities())&&made.pois().equals(old.pois()),"structured sidecars differ "+at);
                    try(var file=AnvilRegionFile.openReadOnly(physical,at.regionX(),at.regionZ())){
                        check(Arrays.equals(made.document().bytes(),file.read(at).orElseThrow()),"physical cold "+at);
                    }
                    live.advance(at,false);
                }
                check(ChunkNbtDocument.read(nativeFull).tag().equals(results.get(A).document().tag())
                        &&Arrays.equals(nativePacket,results.get(A).full().packet().encode()),"actual native structured FULL/packet");
                check(cuts.equals(ADMITTED)&&results.keySet().equals(ADMITTED),"outside admitted centers");
                check(probe.starts.get()==stages(A)+stages(B)&&probe.ends.get()==probe.starts.get(),"missing real staged ring/starts/terrain/decor turns "+probe.starts);
                check(probe.finishes.get()==2&&probe.finished.get()==2,"extra or missing Finish");
                if(Boolean.getBoolean("calcite.referenceSharedStockBiomes")){
                    var stats=live.sharedStockBiomeStats();
                    check(stats!=null&&stats.producers()>0&&stats.reused()>0,"no actual shared biome receipts "+stats);
                    check(stats.leases()==0&&stats.entries()==0&&stats.references()==0&&stats.inFlight()==0,
                            "retained shared biome dependencies "+stats);
                    System.out.println("actual shared biome dependency receipts "+stats);
                }
                for(int z=A.z()-32;z<=A.z()+32;z++)for(int x=A.x()-32;x<=A.x()+32;x++){
                    var p=new ChunkPos(x,z);
                    check(graph.ticketsAt(p.pack()).isEmpty()||ADMITTED.contains(p),"new mutable ticket "+p);
                }
                System.out.printf("two actual overlapping structured ticketed workers: %d real generation stages (%d existing ring stages), two Finish; old raw FULL/packets/sidecars exact, native A semantic FULL+raw packet exact, two physical cold Anvil; only two existing source demands/tickets%n",
                        probe.starts.get(),overlappingRing?2:256);
            }
        }finally{try(var files=Files.walk(physical)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static final class Probe {
        final ThreadLocal<ChunkPos> first=new ThreadLocal<>();
        final CountDownLatch firstStages=new CountDownLatch(2);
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
                            try{check(firstStages.await(90,TimeUnit.SECONDS),"generation overlap timeout");}
                            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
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
