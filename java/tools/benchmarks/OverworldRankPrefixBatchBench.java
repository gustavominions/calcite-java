package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.TcpFrameCodec;
import java.nio.file.*;
import java.util.*;
import java.lang.management.*;
import java.io.*;
import java.security.MessageDigest;

/** Cold fresh stock multi-noise Overworld; no structures, legacy data, tickets, network peers, or TPS. */
public final class OverworldRankPrefixBatchBench {
    private static final String WORLD="minecraft:overworld";
    private static final long SEED=42;
    private static final int MIN_Y=-64, HEIGHT=384, TIMESTAMP=1;
    record Row(ChunkPos at, FreshStockLighting.Generated value, byte[] rawPacket, byte[] framed,
               byte[] reload, byte[] disk, byte[] entities, byte[] pois, long completeNs) {}
    static final com.sun.management.OperatingSystemMXBean OS=ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
    static final com.sun.management.ThreadMXBean THREAD=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);

    public static void main(String[] args)throws Exception {
        if(args.length<3||args.length>4) throw new IllegalArgumentException("baseline|compact|batch|progressive|anchor|anchor-reuse OUTPUT_NEW_DIR ASSET_DIR [span=5]");
        boolean progressive=args[0].equals("progressive"), compact=args[0].equals("compact");
        boolean batch=switch(args[0]){case "baseline","compact"->false;case "batch","progressive","anchor","anchor-reuse"->true;default->throw new IllegalArgumentException(args[0]);};
        Path out=Files.createDirectory(Path.of(args[1])), assets=Path.of(args[2]);
        int span=args.length==4?Integer.parseInt(args[3]):5;
        if(span<1||span>5)throw new IllegalArgumentException("span not 1..5");
        var surfaces=SurfaceAssets.open(assets.resolve("surface.gz")); var carvers=CarverAssets.open(assets.resolve("carver.gz"));
        var templates=StockStructureTemplates.open(assets.resolve("server-26.4.1.jar")); Path facts=assets.resolve("features.gz");
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset",WORLD));
        var level=new NoiseTerrain.Level(MIN_Y,HEIGHT);
        var clock=new LinkedHashMap<ChunkPos,Long>();
        for(int x=0;x<span;x++)for(int z=0;z<span;z++)clock.put(new ChunkPos(x-3,z-1),50L+10*x+z);
        var centers=List.copyOf(clock.keySet()); var ticks=tickCodec(); var tcp=new TcpFrameCodec(256);
        var dirs=List.of(out.resolve("region"),out.resolve("entities"),out.resolve("poi"));
        for(var dir:dirs)Files.createDirectory(dir);
        var feed=SavedChunkFeed.vanilla(dirs.get(0),new SavedChunkFeed.Dimension(MIN_Y,HEIGHT>>4,true),FreshStockLighting::project);
        var memo=StockTerrainMemo.bounded(compact); var rows=new LinkedHashMap<ChunkPos,Row>();
        var counts=new long[3]; for(var at:centers) {
            var passes=FeatureDependencyPlan.passes(at,1);
            counts[0]+=FeatureDependencyPlan.terrainFor(passes).size();counts[1]+=passes.size();counts[2]+=FeatureDependencyPlan.window(at,1).size();
        }
        var beans=ManagementFactory.getGarbageCollectorMXBeans();
        if(!THREAD.isThreadAllocatedMemorySupported()||!THREAD.isThreadAllocatedMemoryEnabled())throw new IllegalStateException("allocation metric unavailable");
        long beforeGC=beans.stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).sum();
        long beforeCycles=beans.stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).sum();
        long cpu=OS.getProcessCpuTime(), allocated=THREAD.getCurrentThreadAllocatedBytes(), start=System.nanoTime();
        // Assets already verified once above; both paths load feature facts once inside the timed scope.
        var existing=FeatureFacts.open(facts); var batchWork=batch?FreshUnstructuredBatch.overworld(centers,SEED,level,surfaces,carvers,existing,templates):null;

        long[] publishNs={0};
        java.util.function.BiConsumer<ChunkPos,FreshStockLighting.Generated> emit=(at,g)->{
            long writing=System.nanoTime();
            try {
                if(!clock.containsKey(at)||rows.containsKey(at))throw new AssertionError("unexpected/duplicate center "+at);
            byte[] packet=g.full().packet().encode(); var frame=new ByteArrayOutputStream(); tcp.write(frame,packet);
            try(var mca=AnvilRegionFile.open(dirs.get(0),at.regionX(),at.regionZ(),true)){
                g.document().writeTo(mca,AnvilCompression.DEFLATE,TIMESTAMP);
            }
            var e=ChunkSidecarNbt.write(EntityChunkData.writeCurrent(at,g.entities()));
            var p=ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(MIN_Y>>4,HEIGHT>>4,g.pois())));
            // Explicitly materialize sidecar witnesses, including empty records. This is a component
            // benchmark, not a claim that the running server writes empty sidecars on admission.
            write(dirs.get(1),at,e);write(dirs.get(2),at,p);
            byte[] reloaded=feed.read(at).orElseThrow().encode(),disk=read(dirs.get(0),at);
            byte[] re=read(dirs.get(1),at),rp=read(dirs.get(2),at);
            if(!Arrays.equals(e,re)||!Arrays.equals(p,rp))throw new AssertionError("sidecar write/read mismatch: "+at);

                rows.put(at,new Row(at,g,packet,frame.toByteArray(),reloaded,disk,re,rp,System.nanoTime()-start));
            } catch(Exception ex){throw new IllegalStateException("publication failed at "+at,ex);}
            publishNs[0]+=System.nanoTime()-writing;
        };
        if(args[0].equals("anchor-reuse")){batchWork.generateAnchorReuse(true,ticks,clock,emit);}
        else if(args[0].equals("anchor")){batchWork.generateAnchorFirst(true,ticks,clock,emit);}
        else if(progressive){ batchWork.generate(true,ticks,clock,emit); }
        else if(batch){
            while(batchWork.advance()){}
            var all=batchWork.finish(true,ticks,clock);for(var at:centers)emit.accept(at,Objects.requireNonNull(all.get(at)));
        } else for(var at:centers) {
            var cohort=FreshStockDecoration.withoutStructures(at,WORLD,SEED,level,source,surfaces,carvers,existing,templates).withStockTerrainMemo(memo);
            while(cohort.advance()){}
            emit.accept(at,FreshStockLighting.finish(at,cohort.take().orElseThrow(),true,ticks,clock.get(at)));
        }
        long wall=System.nanoTime()-start, generationAndLight=wall-publishNs[0];
        cpu=OS.getProcessCpuTime()-cpu;allocated=THREAD.getCurrentThreadAllocatedBytes()-allocated;
        long gcMs=beans.stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).sum()-beforeGC;
        long gcCount=beans.stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).sum()-beforeCycles;
        if(!rows.keySet().equals(clock.keySet()))throw new AssertionError("missing centers");
        var total=MessageDigest.getInstance("SHA-256"); long[] completions=new long[rows.size()];
        Path canonical=Files.createDirectory(out.resolve("exact")),raw=Files.createDirectory(out.resolve("raw"));
        for(int i=0;i<rows.size();i++) {
            var r=rows.get(centers.get(i)); completions[i]=r.completeNs();var g=r.value();
            try(var in=new ByteArrayInputStream(r.framed())) {
                if(!Arrays.equals(r.rawPacket(),tcp.read(in))||tcp.read(in)!=null)throw new AssertionError("framing "+r.at());
            }
            if(!Arrays.equals(r.disk(),g.document().bytes()))throw new AssertionError("persisted record "+r.at());
            if(!ChunkPacket.decode(r.reload()).position().equals(r.at()))throw new AssertionError("reloaded coordinate "+r.at());
            var e=EntityChunkData.readCurrent(r.at(),ChunkSidecarNbt.read(r.entities()));if(!e.entities().equals(g.entities())||!e.diagnostics().isEmpty())throw new AssertionError("entity sidecar "+r.at());
            var poi=PoiChunkData.readCurrent(MIN_Y>>4,HEIGHT>>4,ChunkSidecarNbt.read(r.pois()));
            if(!poi.diagnostics().isEmpty()||!poi.chunk().sections().equals(g.pois()))throw new AssertionError("POI sidecar "+r.at());
            var pkt=g.full().packet();
            String n=r.at().x()+"_"+r.at().z();
            try(var f=new DataOutputStream(Files.newOutputStream(canonical.resolve(n+".bin")));var rf=new DataOutputStream(Files.newOutputStream(raw.resolve(n+".bin")))){
                for (byte[] b:List.of(canonicalPacket(r.rawPacket()),pkt.sections(),canon(g.document().tag().children().get("Heightmaps")),
                    canon(g.document().tag()),canon(ticks.pack(clock.get(r.at()),g.full().ticks())),
                    canon(ChunkSidecarNbt.read(r.entities())),canon(ChunkSidecarNbt.read(r.pois())),canonicalPacket(r.reload()))) {
                    f.writeInt(b.length);f.write(b);
                }
                for(byte[] b:List.of(r.rawPacket(),r.framed(),r.disk(),r.entities(),r.pois(),r.reload())){rf.writeInt(b.length);rf.write(b);}
            }
            byte[] body=Files.readAllBytes(canonical.resolve(n+".bin"));
            var digest=MessageDigest.getInstance("SHA-256").digest(body);total.update(digest);
            System.out.printf(Locale.ROOT,"center %s %.3fms %dB %s%n",n,r.completeNs()/1e6,body.length,HexFormat.of().formatHex(digest));
        }
        Arrays.sort(completions);int n=rows.size();
        System.out.printf(Locale.ROOT,"result mode=%s centers=%d wall_s=%.6f proc_cpu_s=%.6f generation_light_s=%.6f centers_per_s=%.6f allocated_main_B_per_center=%.1f gc_count=%d gc_collection_ms=%d ready_p50_s=%.6f ready_p95_s=%.6f ready_p99_s=%.6f witness=%s baseline_plan=%s memo=%s batch_plan=%s history=%s residency=%s anchor_reuse=%s%n",args[0],n,wall/1e9,cpu/1e9,generationAndLight/1e9,n/(wall/1e9),(double)allocated/n,gcCount,gcMs,percentile(completions,.50),percentile(completions,.95),percentile(completions,.99),HexFormat.of().formatHex(total.digest()),Arrays.toString(counts),batch?"n/a":memo.snapshot(),batch?batchWork.jobs():"n/a",batch?batchWork.historyStats():"n/a",batch?batchWork.residency():"n/a",batch?batchWork.anchorReuseStats():"n/a");
    }
    static double percentile(long[] values,double q){return values[(int)Math.ceil(values.length*q)-1]/1e9;}
    static void write(Path path,ChunkPos at,byte[] b)throws Exception {try(var mca=AnvilRegionFile.open(path,at.regionX(),at.regionZ(),true)){mca.write(at,b,AnvilCompression.DEFLATE,TIMESTAMP);}}
    static byte[] read(Path path,ChunkPos at)throws Exception {try(var mca=AnvilRegionFile.openReadOnly(path,at.regionX(),at.regionZ())){return mca.read(at).orElseThrow();}}
    static byte[] canonicalPacket(byte[] b)throws Exception {var p=ChunkPacket.decode(b);var entities=p.blockEntities().stream().map(e->new ChunkPacket.BlockEntity(e.packedXz(),e.y(),e.kind(),ordered(e.data()))).toList();return new ChunkPacket(p.position(),p.heightmaps(),p.sections(),entities,p.light()).encode();}
    static byte[] canon(Tag t)throws Exception {return NbtCodec.writeNamed(new Named("",ordered(t)));}
    static Tag ordered(Tag t){if(t instanceof CompoundTag c){var map=new TreeMap<String,Tag>();c.children().forEach((k,v)->map.put(k,ordered(v)));return new CompoundTag(map);}if(t instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(OverworldRankPrefixBatchBench::ordered).toList());return t;}
    static SavedChunkTicks tickCodec(){var blocks=VanillaWorldRegistries.v26_4_1();return new SavedChunkTicks(new SavedChunkTicks.Names(){public String name(int id){var v=blocks.commandText(id);int n=v.indexOf('[');return n<0?v:v.substring(0,n);}public int id(String k){return blocks.blockStates().decode(new StringTag(k));}},new SavedChunkTicks.Names(){public String name(int id){return switch(id){case 1->"minecraft:water";case 2->"minecraft:lava";default->throw new IllegalArgumentException("fluid "+id);};}public int id(String k){return switch(k){case "minecraft:water","minecraft:flowing_water"->1;case "minecraft:lava","minecraft:flowing_lava"->2;default->-1;};}});}
}
