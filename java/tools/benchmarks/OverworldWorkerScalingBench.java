package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.TcpFrameCodec;
import java.io.*;
import java.lang.management.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Detached scaling test for disjoint fresh structure-free stock Overworld groups.
 * All requests arrive together. Each group has exclusive generation and region
 * storage; there is no live ticket scheduler, shared-region writer or network.
 */
public final class OverworldWorkerScalingBench {
    private static final String WORLD="minecraft:overworld";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final int TS=1, STRIDE=64;
    private static final com.sun.management.ThreadMXBean THREAD=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
    private static final com.sun.management.OperatingSystemMXBean OS=ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
    record Group(int id,List<ChunkPos> centers,Map<ChunkPos,Long> times,Path region,Path entity,Path poi,int terrainCount) {}
    record Row(int group,ChunkPos pos,long readyNs,byte[][] raw,byte[] ticks) {}
    record Result(List<Row> rows,long cpuNs,long allocatedBytes,int groups,long workNs,long readyFirstNs) {}

    public static void main(String[] args)throws Exception {
        if(args.length<6||args.length>7) throw new IllegalArgumentException("baseline|batch|progressive|anchor|anchor-reuse OUT_NEW_DIR ASSETS GROUPS SPAN WORKERS [SEED=42]");
        String mode=args[0];if(!List.of("baseline","batch","progressive","anchor","anchor-reuse").contains(mode))throw new IllegalArgumentException("mode");
        Path output=Path.of(args[1]), assets=Path.of(args[2]); int count=Integer.parseInt(args[3]), span=Integer.parseInt(args[4]), workers=Integer.parseInt(args[5]);
        long seed=args.length==7?Long.parseLong(args[6]):42;
        if(count<1||count>12||span<1||span>5||workers<1||workers>count||workers>6)throw new IllegalArgumentException("groups 1..12; span 1..5; workers 1..min(groups,6)");
        Files.createDirectory(output);var groups=groups(output,count,span);
        if(THREAD==null||!THREAD.isThreadAllocatedMemorySupported()||!THREAD.isThreadAllocatedMemoryEnabled()||!THREAD.isThreadCpuTimeSupported()||!THREAD.isThreadCpuTimeEnabled()||OS==null)
            throw new IllegalStateException("unsupported CPU/allocation accounting");
        int countCenters=count*span*span;
        var collectors=ManagementFactory.getGarbageCollectorMXBeans();
        System.out.printf(Locale.ROOT,"config mode=%s seed=%d groups=%d span=%d workers=%d centers=%d cpu=%d heap=%d gc=%s disjoint_terrain_positions=%d%n",
                mode,seed,count,span,workers,countCenters,Runtime.getRuntime().availableProcessors(),Runtime.getRuntime().maxMemory(),
                collectors.stream().map(MemoryManagerMXBean::getName).toList(),groups.stream().mapToInt(Group::terrainCount).sum());
        // Immutable facts may be shareable, but isolate all lazy caches for this test.
        // Sequential setup is separately reported; a worker-local decoded template HashMap
        // is NOT assumed to be safe to share across workers.
        long setup=System.nanoTime();var lanes=new ArrayList<Lane>(workers);
        for(int w=0;w<workers;w++)lanes.add(new Lane(assets,seed,w));
        long setupNs=System.nanoTime()-setup;
        System.out.printf(Locale.ROOT,"setup_s=%.6f%n",setupNs/1e9);
        var queue=new AtomicInteger();
        var release=new CountDownLatch(1);var ready=new CountDownLatch(workers);
        var starts=new long[1];
        var pool=Executors.newFixedThreadPool(workers,Thread.ofPlatform().name("detached-generation-",0).factory());
        var futures=new ArrayList<Future<Result>>(workers);
        try {
            for(var lane:lanes)futures.add(pool.submit(()->{
                ready.countDown();release.await(); // happens-before publication of starts[0]
                long begin=System.nanoTime(),cpu=THREAD.getCurrentThreadCpuTime(),alloc=THREAD.getCurrentThreadAllocatedBytes();
                var rows=new ArrayList<Row>();int done=0;
                for(int j;(j=queue.getAndIncrement())<groups.size();) {
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    lane.run(mode,groups.get(j),starts[0],rows);done++;
                }
                long first=rows.stream().mapToLong(Row::readyNs).min().orElse(-1);
                return new Result(rows,THREAD.getCurrentThreadCpuTime()-cpu,THREAD.getCurrentThreadAllocatedBytes()-alloc,done,System.nanoTime()-begin,first);
            }));
            ready.await();
            long gcMs=collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).sum();
            long gcCount=collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).sum();
            long cpu=OS.getProcessCpuTime();starts[0]=System.nanoTime();release.countDown();
            var results=new ArrayList<Result>(workers);
            for(var f:futures)results.add(f.get());
            long wall=System.nanoTime()-starts[0];cpu=OS.getProcessCpuTime()-cpu;
            gcMs=collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).sum()-gcMs;
            gcCount=collectors.stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).sum()-gcCount;
            // Linux lifetime peak including asset setup through the measured interval, before witness export.
            long peakRss=peakRssKiB();var rows=new ArrayList<Row>(countCenters);
            for(int i=0;i<results.size();i++){var r=results.get(i);rows.addAll(r.rows());
                System.out.printf(Locale.ROOT,"lane %d groups=%d work_ms=%.3f cpu_ms=%.3f allocation=%d first_ms=%.3f%n",i,r.groups(),r.workNs()/1e6,r.cpuNs()/1e6,r.allocatedBytes(),r.readyFirstNs()/1e6);
            }
            rows.sort(Comparator.comparingInt(Row::group).thenComparingInt(r->r.pos().x()).thenComparingInt(r->r.pos().z()));
            var expected=groups.stream().flatMap(g->g.centers().stream()).toList();
            if(!expected.equals(rows.stream().map(Row::pos).toList()))throw new IllegalStateException("missing, duplicated or reordered result");
            String digest=writeWitnesses(output,rows);long[] completion=rows.stream().mapToLong(Row::readyNs).sorted().toArray();
            long workerCpu=results.stream().mapToLong(Result::cpuNs).sum(),allocated=results.stream().mapToLong(Result::allocatedBytes).sum();
            System.out.printf(Locale.ROOT,"result mode=%s workers=%d centers=%d wall_s=%.6f proc_cpu_s=%.6f worker_cpu_s=%.6f allocated_worker_B_per_center=%.1f gc_count=%d gc_collection_ms=%d peak_rss_kib_including_setup=%d centers_per_s=%.6f first_s=%.6f p50_s=%.6f p95_s=%.6f p99_s=%.6f witness=%s%n",
                    mode,workers,countCenters,wall/1e9,cpu/1e9,workerCpu/1e9,(double)allocated/countCenters,gcCount,gcMs,peakRss,countCenters/(wall/1e9),completion[0]/1e9,quantile(completion,.50),quantile(completion,.95),quantile(completion,.99),digest);
        } finally {release.countDown(); for(var f:futures)if(!f.isDone()) f.cancel(true);pool.shutdownNow();if(!pool.awaitTermination(60,TimeUnit.SECONDS))throw new IllegalStateException("detached workers did not stop");}
    }

    static List<Group> groups(Path root,int count,int span)throws IOException {
        var output=new ArrayList<Group>();var all=new HashSet<ChunkPos>();var allRegionFiles=new HashSet<ChunkPos>();
        for(int g=0;g<count;g++){
            int ox=-3+STRIDE*g,oz=-1;var centers=new ArrayList<ChunkPos>();var times=new LinkedHashMap<ChunkPos,Long>();
            var local=new HashSet<ChunkPos>();var regionFiles=new HashSet<ChunkPos>();
            for(int dx=0;dx<span;dx++)for(int dz=0;dz<span;dz++){
                var at=new ChunkPos(ox+dx,oz+dz);centers.add(at);times.put(at,50L+g*1000+dx*10+dz);
                local.addAll(FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1)));
                regionFiles.add(new ChunkPos(at.regionX(),at.regionZ()));
            }
            if(!Collections.disjoint(all,local)||!Collections.disjoint(allRegionFiles,regionFiles))
                throw new IllegalArgumentException("group "+g+" overlaps terrain/region file");
            all.addAll(local);allRegionFiles.addAll(regionFiles);
            var dir=Files.createDirectory(root.resolve("group-"+g));
            output.add(new Group(g,List.copyOf(centers),Map.copyOf(times),Files.createDirectory(dir.resolve("region")),Files.createDirectory(dir.resolve("entities")),Files.createDirectory(dir.resolve("poi")),local.size()));
        }
        return List.copyOf(output);
    }

    private static final class Lane {
        final SurfaceAssets surface;final CarverAssets carver;final StockStructureTemplates template;final FeatureFacts facts;
        final long seed;final SavedChunkTicks ticks;final TcpFrameCodec frame=new TcpFrameCodec(256);final int lane;
        Lane(Path assets,long seed,int lane)throws IOException {
            this.seed=seed;this.lane=lane;surface=SurfaceAssets.open(assets.resolve("surface.gz"));carver=CarverAssets.open(assets.resolve("carver.gz"));
            template=StockStructureTemplates.open(assets.resolve("server-26.4.1.jar"));facts=FeatureFacts.open(assets.resolve("features.gz"));
            ticks=OverworldRankPrefixBatchBench.tickCodec();
        }
        void run(String mode,Group g,long start,List<Row> output)throws Exception {
            var feed=SavedChunkFeed.vanilla(g.region(),new SavedChunkFeed.Dimension(-64,24,true),FreshStockLighting::project);
            var received=new HashSet<ChunkPos>();
            java.util.function.BiConsumer<ChunkPos,FreshStockLighting.Generated> emit=(at,value)->{
                if(Thread.currentThread().isInterrupted())throw new CancellationException();
                if(!g.times().containsKey(at)||!received.add(at))throw new IllegalStateException("unrequested/duplicated center "+at);
                try {output.add(publish(g,at,value,feed,start));}catch(IOException ex){throw new UncheckedIOException(ex);}
            };
            if(mode.equals("baseline")){
                var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset",WORLD));
                var memo=StockTerrainMemo.bounded(false); // new memo per disjoint group in both test axes
                for(var center:g.centers()){
                    var cohort=FreshStockDecoration.withoutStructures(center,WORLD,seed,LEVEL,source,surface,carver,facts,template).withStockTerrainMemo(memo);
                    while(cohort.advance())if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    emit.accept(center,FreshStockLighting.finish(center,cohort.take().orElseThrow(),true,ticks,g.times().get(center)));
                }
            } else {
                var batch=FreshUnstructuredBatch.overworld(g.centers(),seed,LEVEL,surface,carver,facts,template);
                if(mode.equals("progressive"))batch.generate(true,ticks,g.times(),emit);
                else if(mode.equals("anchor"))batch.generateAnchorFirst(true,ticks,g.times(),emit);
                else if(mode.equals("anchor-reuse"))batch.generateAnchorReuse(true,ticks,g.times(),emit);
                else{
                    while(batch.advance())if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    var completed=batch.finish(true,ticks,g.times());
                    for(var at:g.centers())emit.accept(at,completed.get(at));
                }
            }
            if(received.size()!=g.centers().size())throw new IllegalStateException("missing center");
        }
        Row publish(Group g,ChunkPos at,FreshStockLighting.Generated v,SavedChunkFeed feed,long start)throws IOException {
            byte[] packet=v.full().packet().encode();var framed=new ByteArrayOutputStream();frame.write(framed,packet);
            byte[] original=v.document().bytes(),e=ChunkSidecarNbt.write(EntityChunkData.writeCurrent(at,v.entities())),
                    p=ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(-4,24,v.pois())));
            write(g.region(),at,original);write(g.entity(),at,e);write(g.poi(),at,p);
            byte[] disk=read(g.region(),at),re=read(g.entity(),at),rp=read(g.poi(),at),reload=feed.read(at).orElseThrow().encode();
            long ready=System.nanoTime()-start;
            if(!Arrays.equals(original,disk)||!Arrays.equals(e,re)||!Arrays.equals(p,rp))throw new IOException("Anvil roundtrip "+at);
            byte[] tick=encode(ticks.pack(g.times().get(at),v.full().ticks()));
            return new Row(g.id(),at,ready,new byte[][]{packet,framed.toByteArray(),disk,re,rp,reload},tick);
        }
    }
    static void write(Path dir,ChunkPos at,byte[] b)throws IOException{try(var region=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){region.write(at,b,AnvilCompression.DEFLATE,TS);}}
    static byte[] read(Path dir,ChunkPos at)throws IOException{try(var region=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}}
    static byte[] encode(Tag t)throws IOException{return NbtCodec.writeNamed(new Named("",t));}
    static Tag tag(byte[] b)throws IOException{return NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS).tag();}
    static double quantile(long[] a,double q){return a[(int)Math.ceil(a.length*q)-1]/1e9;}
    static long peakRssKiB(){try(var lines=Files.lines(Path.of("/proc/self/status"))){return lines.filter(s->s.startsWith("VmHWM:")).mapToLong(s->Long.parseLong(s.trim().split("\\s+")[1])).findFirst().orElse(-1);}catch(IOException error){return -1;}}
    static String writeWitnesses(Path out,List<Row> rows)throws Exception{
        var exact=Files.createDirectory(out.resolve("exact"));var raw=Files.createDirectory(out.resolve("raw"));var total=MessageDigest.getInstance("SHA-256");var tcp=new TcpFrameCodec(256);
        for(var r:rows){var b=r.raw();var at=r.pos();var packet=ChunkPacket.decode(b[0]);
            if(!packet.position().equals(at)||!ChunkPacket.decode(b[5]).position().equals(at))throw new AssertionError("position");
            try(var in=new ByteArrayInputStream(b[1])){if(!Arrays.equals(tcp.read(in),b[0])||tcp.read(in)!=null)throw new AssertionError("frame");}
            var doc=(CompoundTag)tag(b[2]);var tick=(CompoundTag)tag(r.ticks());
            for(String k:List.of("LastUpdate","block_ticks","fluid_ticks"))if(!Objects.equals(doc.children().get(k),tick.children().get(k)))throw new AssertionError("saved ticks "+at+" "+k);
            byte[][] fields={OverworldRankPrefixBatchBench.canonicalPacket(b[0]),packet.sections(),OverworldRankPrefixBatchBench.canon(doc.children().get("Heightmaps")),OverworldRankPrefixBatchBench.canon(doc),OverworldRankPrefixBatchBench.canon(tick),
                    OverworldRankPrefixBatchBench.canon(tag(b[3])),OverworldRankPrefixBatchBench.canon(tag(b[4])),OverworldRankPrefixBatchBench.canonicalPacket(b[5])};
            String name=at.x()+"_"+at.z()+".bin";
            byte[] digest=writeFields(exact.resolve(name),fields);writeFields(raw.resolve(name),b);total.update(digest);
            System.out.printf(Locale.ROOT,"center %d %d %d %.3fms %s%n",r.group(),at.x(),at.z(),r.readyNs()/1e6,HexFormat.of().formatHex(digest));
        }
        return HexFormat.of().formatHex(total.digest());
    }
    static byte[] writeFields(Path file,byte[][] fields)throws Exception {
        var sha=MessageDigest.getInstance("SHA-256");
        try(var stream=new DataOutputStream(new java.security.DigestOutputStream(Files.newOutputStream(file),sha))){
            for(byte[] f:fields){stream.writeInt(f.length);stream.write(f);}
        }
        return sha.digest();
    }
}
