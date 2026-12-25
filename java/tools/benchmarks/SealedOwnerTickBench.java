package calcite.runtime;

import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;

/** Exact stock lease, owner work queue, fixed-width physical executor and real Anvil
 *  publications. Gate is only for the controlled ordinary same-snapshot comparison.
 *  This is an owner scheduler fixture, not an unrestricted game server TPS benchmark. */
public final class SealedOwnerTickBench {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=ticks();
    // Exact supported fixture shapes; two is the original invocation default.
    private static final int WIDTH=Integer.getInteger("calcite.bench.width",2), BUDGET=WIDTH;
    private static final ChunkPos A=new ChunkPos(-33,31),B=new ChunkPos(-32,31),
        C=new ChunkPos(-33,32),E=new ChunkPos(-32,32),D=new ChunkPos(160,160);
    private static final List<ChunkPos> FRESH=WIDTH==4?List.of(A,B,C,E):List.of(A,B);
    private static final List<ChunkPos> DEMANDS=java.util.stream.Stream.concat(FRESH.stream(),java.util.stream.Stream.of(D)).toList();
    private static final long TICK=50_000_000L;
    private static final com.sun.management.OperatingSystemMXBean OS=
        (com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
    private static final com.sun.management.ThreadMXBean THREADS=
        (com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();

    private record Assets(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures structures) {
        static Assets open()throws IOException {
            var bundle=asset("VANILLA_BUNDLE");
            return new Assets(SurfaceAssets.open(asset("SURFACE_ASSETS")),CarverAssets.open(asset("CARVER_ASSETS")),
                    asset("FEATURE_FACTS"),new StockWorldGeneration.Structures(StructureAssets.open(asset("STRUCTURE_ASSETS"),bundle),
                    JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle)));
        }
        StockWorldGeneration generation(SavedWorldStart owner)throws IOException {
            return owner.stockGeneration(DIM,surfaces,carvers,facts,structures);
        }
        private static Path asset(String suffix){return Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_"+suffix),suffix));}
    }
    private record Receipt(Map<String,byte[]> slots,byte[] packet,long time) {}
    private record Trial(String mode,Map<ChunkPos,Receipt> receipts,Map<ChunkPos,List<ChunkPos>> inputs) {}

    /** All storage work delegates to the actual lease. No generated data is mocked. */
    private static final class Observations implements TicketedStockChunks.Storage {
        final TicketedStockChunks.Storage real;
        final boolean gate;
        final CountDownLatch allRead=new CountDownLatch(FRESH.size());
        final Map<ChunkPos,List<ChunkPos>> inputs=new ConcurrentHashMap<>();
        final LongAdder loads=new LongAdder(), neighbors=new LongAdder(), ordinaryPublishes=new LongAdder(),
            captureAttempts=new LongAdder(), captures=new LongAdder(), ready=new LongAdder(), stale=new LongAdder(),
            withdrawn=new LongAdder(), gateNanos=new LongAdder();
        final Map<ChunkPos,Long> loadedAt=new ConcurrentHashMap<>(), publishedAt=new ConcurrentHashMap<>();
        final long start;
        Observations(TicketedStockChunks.Storage real,boolean gate,long start){this.real=real;this.gate=gate;this.start=start;}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{return real.load(p);}
        public Optional<FreshStockLighting.Full> load(ChunkPos p,AtomicBoolean permit,TicketedStockChunks.Generate gen)throws IOException{
            loads.increment();loadedAt.put(p,System.nanoTime()-start);return real.load(p,permit,gen);
        }
        public List<ChunkNbtDocument> neighbors(ChunkPos p)throws IOException {
            neighbors.increment();
            var docs=real.neighbors(p);
            inputs.put(p,docs.stream().map(ChunkNbtDocument::position).toList());
            if(gate&&FRESH.contains(p)){
                long t=System.nanoTime();allRead.countDown();
                try{if(!allRead.await(60,TimeUnit.SECONDS))throw new IOException("ordinary snapshots not all captured");}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException(interrupted);}
                gateNanos.add(System.nanoTime()-t);
            }
            return docs;
        }
        public Optional<SealedFreshReadSet> captureSealedFreshReadSets(List<FreshLane> lanes,int slots)throws IOException {
            captureAttempts.increment();
            var captured=real.captureSealedFreshReadSets(lanes,slots);
            if(captured.isPresent()) {
                check(slots==WIDTH&&lanes.size()==FRESH.size()&&new HashSet<>(lanes.stream().map(FreshLane::position).toList()).equals(Set.copyOf(FRESH)),
                        "unexpected sealed lane set");
                captures.increment();
                for(var lane:lanes)inputs.put(lane.position(),List.of()); // actual absence witness
            }
            return captured;
        }
        public FreshPublication publishSealedFresh(SealedFreshReadSet group,FreshLane lane,FreshStockLighting.Generated row)throws IOException {
            var result=real.publishSealedFresh(group,lane,row);
            switch(result.status()){
                case READY->{ready.increment();publishedAt.put(lane.position(),System.nanoTime()-start);}
                case STALE->stale.increment();
                case WITHDRAWN->withdrawn.increment();
            }
            return result;
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated row,AtomicBoolean permit)throws IOException {
            ordinaryPublishes.increment();
            var result=real.publishIfAbsent(p,row,permit);
            if(result.isPresent())publishedAt.put(p,System.nanoTime()-start);
            return result;
        }
        public void save(ChunkPos p,ChunkNbtDocument a,ChunkNbtDocument b,AtomicBoolean permit)throws IOException {
            real.save(p,a,b,permit);
        }
    }

    public static void main(String[] args)throws Exception {
        Locale.setDefault(Locale.ROOT);
        check(WIDTH==2||WIDTH==4,"fixture width must be 2 or 4");
        check(args.length==2&&Set.of("controlled","natural").contains(args[0]),"usage: controlled|natural AB|BA|A|B");
        var assets=Assets.open();
        var root=Files.createTempDirectory("calcite-owner-tick-bench");
        try {
            var base=Files.createDirectories(root.resolve("prepared")); prepare(base,assets);
            var results=new ArrayList<Trial>();
            for(char mode:args[1].toCharArray()) {
                check(mode=='A'||mode=='B',"bad mode");
                var save=Files.createDirectories(root.resolve("trial-"+results.size()));
                copy(base,save);
                results.add(run(save,assets,mode=='B',args[0].equals("controlled")));
                if(results.size()>1)compare(results.getFirst(),results.getLast(),args[0].equals("controlled"));
            }
        }finally {
            try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }

    private static void prepare(Path root,Assets assets)throws Exception {
        SavedWorldStartTest.setUp(root);configure(root);
        try(var world=SavedWorldStart.open(root)){
            var generator=assets.generation(world);
            var storage=world.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            var inputs=storage.neighbors(D);check(inputs.isEmpty(),"independent fixture is not fresh");
            var cohort=generator.begin(D,inputs);while(cohort.advance()){}
            var generated=FreshStockLighting.finish(D,cohort.take().orElseThrow(),true,TICKS,42);
            storage.publishIfAbsent(D,generated,new AtomicBoolean(true)).orElseThrow();
        }
    }
    private static void copy(Path source,Path dest)throws IOException {
        try(var files=Files.walk(source)){
            for(var p:files.toList()){
                var out=dest.resolve(source.relativize(p));
                if(Files.isDirectory(p))Files.createDirectories(out);else Files.copy(p,out);
            }
        }
    }
    private static Trial run(Path root,Assets assets,boolean sealed,boolean controlled)throws Exception {
        String mode=sealed?"B":"A";
        var bodies=new LinkedHashMap<ChunkPos,byte[]>();
        Map<ChunkPos,List<ChunkPos>> inputs;
        try(var world=SavedWorldStart.open(root)) {
            var generator=assets.generation(world);
            check(generator.supportsFreshBatchShape(),"incompatible stock shape");
            var spec=new TicketedStockWorld.Spec(generator,TICKS,w->{throw new AssertionError("fixture uses owner queue directly");},
                    2,2,WIDTH,BUDGET,()->true,ignored->{});
            if(sealed)spec=spec.withSealedFreshGroups();
            var real=world.openStockChunkStorage(spec.dimension(),spec.settings(),spec.ticks(),FreshStockLighting::project);
            // Physical workers are prestarted in both modes. Asset/open costs not timed.
            var executor=(ThreadPoolExecutor)Executors.newFixedThreadPool(spec.workers());
            executor.prestartAllCoreThreads();
            var time=new AtomicLong(100);
            var ready=new LinkedHashMap<ChunkPos,Long>();
            var cpu0=OS.getProcessCpuTime();var alloc0=THREADS.getTotalThreadAllocatedBytes();
            var gc0=gc();
            long start=System.nanoTime();
            var storage=new Observations(real,controlled&&!sealed,start);
            try(var level=new TicketedStockLevel(spec.view(),spec.simulation(),storage,spec.generation(),executor,spec.sky(),
                    spec.ticks(),time::get,BOUNDS,spec.sealedFreshGroups())) {
                var queue=new PlayerChunkWorkQueue(level);
                var errors=new LinkedHashMap<ChunkPos,IOException>();
                level.restoreTickets(FRESH.stream().map(SealedOwnerTickBench::ticket).toList());
                var admission=level.fullDemand();
                check(admission.size()==FRESH.size()&&new HashSet<>(admission).equals(Set.copyOf(FRESH)),"unexpected initial demand");
                // All fresh jobs receive game time 100. D arrives next owner tick,
                // priority identical in A/B; group may not borrow the fresh lanes' slots.
                for(long tick=0;;tick++) {
                    time.set(100+tick);
                    if(tick==1)level.restoreTickets(List.of(ticket(D)));
                    queue.advance(spec.workPerTick(),errors::putIfAbsent);
                    if(!errors.isEmpty())throw errors.values().iterator().next();
                    for(var pos:DEMANDS)if(level.available(pos))ready.putIfAbsent(pos,System.nanoTime()-start);
                    if(ready.size()==DEMANDS.size())break;
                    check(System.nanoTime()-start<TimeUnit.SECONDS.toNanos(180),"readiness deadline");
                    long next=start+(tick+1)*TICK;
                    while(System.nanoTime()<next)LockSupport.parkNanos(Math.max(1,next-System.nanoTime()));
                }
                long end=System.nanoTime();
                long cpu=OS.getProcessCpuTime()-cpu0, alloc=THREADS.getTotalThreadAllocatedBytes()-alloc0;
                long[] gc1=gc();
                inputs=Map.copyOf(storage.inputs);
                var latency=new ArrayList<Long>();
                for(var pos:DEMANDS)latency.add(ready.get(pos)-(FRESH.contains(pos)?0:TICK));
                latency.sort(null);
                long first=FRESH.stream().mapToLong(ready::get).min().orElseThrow();
                long freshLast=FRESH.stream().mapToLong(ready::get).max().orElseThrow();
                System.out.printf("METRIC mode=%s width=%d wall_ms=%.3f cpu_ms=%.3f allocated_B=%d gc_count=%d gc_ms=%d first_fresh_ms=%.3f fresh_last_ms=%.3f p50_ms=%.3f p95_ms=%.3f gate_sum_ms=%.3f loads=%d neighbors=%d ordinary=%d capture_attempt=%d capture=%d sealed_ready=%d stale=%d withdrawn=%d fresh_per_s=%.3f arrival_per_s=%.3f%n",
                        mode,WIDTH,ms(end-start),ms(cpu),alloc,gc1[0]-gc0[0],gc1[1]-gc0[1],ms(first),ms(freshLast),
                        ms(latency.get((int)Math.ceil(.50*latency.size())-1)),ms(latency.get((int)Math.ceil(.95*latency.size())-1)),
                        ms(storage.gateNanos.sum()),storage.loads.sum(),storage.neighbors.sum(),storage.ordinaryPublishes.sum(),storage.captureAttempts.sum(),
                        storage.captures.sum(),storage.ready.sum(),storage.stale.sum(),storage.withdrawn.sum(),
                        FRESH.size()*1e9/freshLast,DEMANDS.size()*1e9/(end-start));
                System.out.println("ADMISSION mode="+mode+" fresh="+admission+" inputs="+inputs);
                for(var pos:DEMANDS){
                    var body=level.full(pos).orElseThrow();
                    bodies.put(pos,body.packet().encode());
                    System.out.printf("READY mode=%s chunk=%s load_ms=%.3f durable_ms=%.3f owner_ms=%.3f%n",mode,pos,
                            ms(storage.loadedAt.getOrDefault(pos,-1L)),ms(storage.publishedAt.getOrDefault(pos,-1L)),ms(ready.get(pos)));
                }
                check(storage.loads.sum()>=1,"independent work never loaded");
                if(sealed)check(storage.captures.sum()==1&&storage.ready.sum()==FRESH.size()&&storage.ordinaryPublishes.sum()==0&&storage.stale.sum()==0,
                             "experiment fell back; no shared-snapshot performance claim");
                else check(storage.ordinaryPublishes.sum()==FRESH.size()&&storage.captures.sum()==0,"ordinary path not independent");
                if(controlled)for(var pos:FRESH)check(inputs.getOrDefault(pos,List.of(D)).isEmpty(),"not the same empty snapshot");
            }finally {
                executor.shutdown();check(executor.awaitTermination(120,TimeUnit.SECONDS),"worker did not finish");
            }
        }
        // Verify the exact saved record after the exclusive original lease was closed.
        var receipts=new LinkedHashMap<ChunkPos,Receipt>();
        try(var reopened=SavedWorldStart.open(root)) {
            var generator=assets.generation(reopened);
            var real=reopened.openStockChunkStorage(DIM,generator.settings(),TICKS,FreshStockLighting::project);
            for(var pos:DEMANDS){
                var saved=real.load(pos).orElseThrow();
                var packet=saved.packet().encode();
                check(Arrays.equals(packet,bodies.get(pos)),"owner packet differs after durable reopen "+pos);
                var slots=new LinkedHashMap<String,byte[]>();
                var realm=root.resolve("dimensions/minecraft/overworld");
                for(String folder:List.of("region","entities","poi")){
                    // Null means no physical record. Compare both presence and exact NBT bytes.
                    try(var file=AnvilRegionFile.openReadOnly(realm.resolve(folder),pos.regionX(),pos.regionZ())){
                        slots.put(folder,file.read(pos).orElse(null));
                    }catch(NoSuchFileException absent){slots.put(folder,null);}
                }
                var tag=saved.document().tag().children().get("LastUpdate");
                long time=tag instanceof LongTag t?t.value():-1;
                if(FRESH.contains(pos))check(time==100,"initial admission game time changed "+pos);
                receipts.put(pos,new Receipt(slots,packet,time));
                System.out.printf("RECEIPT mode=%s chunk=%s terrain_B=%d entities_B=%d poi_B=%d packet_B=%d raw_terrain=%s canonical_terrain=%s packet=%s LastUpdate=%d%n",mode,pos,
                        size(slots.get("region")),size(slots.get("entities")),size(slots.get("poi")),packet.length,
                        digest(slots.get("region")),digest(canonical(slots.get("region"))),digest(packet),time);
            }
        }
        return new Trial(mode,receipts,inputs);
    }

    private static void compare(Trial a,Trial b,boolean controlled)throws Exception {
        boolean equalInputs=a.inputs().equals(b.inputs());
        boolean raw=true,canonical=true,packet=true;
        int exact=0;
        for(var pos:DEMANDS){
            var x=a.receipts().get(pos);var y=b.receipts().get(pos);
            for(String folder:x.slots().keySet()){
                boolean same=Arrays.equals(x.slots().get(folder),y.slots().get(folder));
                raw&=same;if(same)exact++;
                canonical&=Arrays.equals(canonical(x.slots().get(folder)),canonical(y.slots().get(folder)));
            }
            boolean match=Arrays.equals(x.packet(),y.packet());packet&=match;
            check(x.time()==y.time(),"admission time differed "+pos);
        }
        System.out.printf("COMPARE %s%s equal_inputs=%b raw_slots=%b exact_slots=%d/%d canonical_slots=%b exact_packets=%b%n",
                a.mode(),b.mode(),equalInputs,raw,exact,3*DEMANDS.size(),canonical,packet);
        if(controlled)check(equalInputs&&canonical&&packet,"controlled same-snapshot persisted output mismatch");
        if(equalInputs)check(canonical&&packet,"same snapshot represented differing result");
    }

    private static byte[] canonical(byte[] raw)throws IOException {
        if(raw==null)return null;
        var named=NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS);
        return NbtCodec.writeNamed(new Named(named.name(),sorted(named.tag())));
    }
    private static Tag sorted(Tag tag){
        if(tag instanceof CompoundTag compound){
            var keys=new TreeMap<String,Tag>();compound.children().forEach((k,v)->keys.put(k,sorted(v)));return new CompoundTag(keys);
        }
        if(tag instanceof ListTag list)return new ListTag(list.elementType(),list.elements().stream().map(SealedOwnerTickBench::sorted).toList());
        return tag;
    }
    private static int size(byte[] bytes){return bytes==null?0:bytes.length;}
    private static String digest(byte[] bytes)throws Exception{
        return bytes==null?"absent":HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static long[] gc(){
        var beans=ManagementFactory.getGarbageCollectorMXBeans();
        return new long[]{beans.stream().mapToLong(x->Math.max(0,x.getCollectionCount())).sum(),
            beans.stream().mapToLong(x->Math.max(0,x.getCollectionTime())).sum()};
    }
    private static double ms(long ns){return ns<0?-1:ns/1e6;}
    private static TicketSavedData.Restored ticket(ChunkPos p){return new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33));}
    private static void configure(Path root)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        Named named;
        try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(file))){
            named=NbtCodec.readNamed(input.readAllBytes(),NbtCodec.DEFAULT_LIMITS);
        }
        var metadata=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)metadata.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(DIM)));
        dimensions.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",source)))));
        data.put("dimensions",new CompoundTag(dimensions));data.put("generate_structures",new ByteTag((byte)0));
        metadata.put("data",new CompoundTag(data));
        try(var stream=new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))){
            stream.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(metadata))));
        }
    }
    private static SavedChunkTicks ticks(){
        var blocks=VanillaWorldRegistries.v26_4_1();
        return new SavedChunkTicks(new SavedChunkTicks.Names(){
            public String name(int id){var text=blocks.commandText(id);int n=text.indexOf('[');return n<0?text:text.substring(0,n);}
            public int id(String key){return blocks.blockStates().decode(new StringTag(key));}
        },new SavedChunkTicks.Names(){
            public String name(int id){return switch(id){case 1->"minecraft:water";case 2->"minecraft:lava";default->throw new IllegalArgumentException();};}
            public int id(String name){return switch(name){case "minecraft:water"->1;case "minecraft:lava"->2;default->throw new IllegalArgumentException();};}
        });
    }

    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
