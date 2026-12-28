package calcite.world;

// Detached stock portion of Calcite render/generate.calx checked/each_way (CAL-2493, MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.SavedMapRenderer.Area;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Actual fresh-stock worker runs, privately saved, compared in native scan order.
 * This is a standalone generation checker, not a live ticket/neighbor scheduler test. */
public final class StockGeneratorChecker {
    public static final int MAX_WORKERS=256,MAX_WIDTHS=8,MAX_CHUNKS=262144;
    private static final int BATCH=1024;
    private static final long PROGRESS_NANOS=10_000_000_000L;
    private StockGeneratorChecker(){}
    public record Run(int workers,boolean reversed){}
    public record Done(Run run,int chunks,int peakActive,int sharedPairs,int sharedTerrainPairs,int sharedGeneratedTerrain,
                       int sharedStructureProofs,int sharedAdaptedBases,int verifiedStructureBases,
                       int sharedSquares,int sharedTerrainSquares,int peakOutstanding,int regionOpens){
        public Done(Run run,int chunks,int peakActive){this(run,chunks,peakActive,0,0,0,0,0,0,0,0,0,0);}
        public Done(Run run,int chunks,int peakActive,int sharedPairs){this(run,chunks,peakActive,sharedPairs,0,0,0,0,0,0,0,0,0);}
        public Done(Run run,int chunks,int peakActive,int sharedPairs,int sharedTerrainPairs,int sharedGeneratedTerrain,
                    int sharedStructureProofs,int sharedAdaptedBases,int verifiedStructureBases){
            this(run,chunks,peakActive,sharedPairs,sharedTerrainPairs,sharedGeneratedTerrain,sharedStructureProofs,
                    sharedAdaptedBases,verifiedStructureBases,0,0,0,0);
        }
        public Done(Run run,int chunks,int peakActive,int sharedPairs,int sharedTerrainPairs,int sharedGeneratedTerrain,
                    int sharedStructureProofs,int sharedAdaptedBases,int verifiedStructureBases,int sharedSquares,int sharedTerrainSquares){
            this(run,chunks,peakActive,sharedPairs,sharedTerrainPairs,sharedGeneratedTerrain,sharedStructureProofs,
                    sharedAdaptedBases,verifiedStructureBases,sharedSquares,sharedTerrainSquares,0,0);
        }
    }
    /** Private scratch MCA owner. Only this thread writes, and the ordinary
     * durable per-record barriers remain intact. Reuse at most eight
     * descriptors within each native batch; close/fence before comparison. */
    static final class ScratchRegions implements AutoCloseable {
        private static final int LIMIT=8;
        private final Path folder;
        private final LinkedHashMap<ChunkPos,AnvilRegionFile> open=new LinkedHashMap<>(16,.75f,true);
        int opens;
        ScratchRegions(Path folder){this.folder=folder;}
        void append(ChunkPos pos,ChunkNbtDocument doc)throws IOException{
            if(!pos.equals(doc.position()))throw new IOException("unexpected scratch generation body "+pos);
            var key=new ChunkPos(pos.regionX(),pos.regionZ());
            var file=open.get(key);
            if(file==null){
                if(open.size()==LIMIT){
                    var oldest=open.pollFirstEntry();oldest.getValue().close();
                }
                file=AnvilRegionFile.open(folder,key.x(),key.z(),true);
                open.put(key,file);opens++;
            }
            if(!file.diagnostics().isEmpty()||file.hasChunk(pos))throw new IOException("unexpected scratch Anvil slot "+pos);
            doc.writeTo(file,AnvilCompression.DEFLATE,0);
        }
        int held(){return open.size();}
        @Override public void close()throws IOException{
            IOException failure=null;
            while(!open.isEmpty())try{open.pollFirstEntry().getValue().close();}
            catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
            if(failure!=null)throw failure;
        }
    }
    public record Mismatch(ChunkPos chunk,Run baseline,Run compared,BlockPos at,
                           String kind,String before,String after,List<String> parts){
        public Mismatch {parts=List.copyOf(parts);}
    }
    public record Result(int chunks,List<Done> runs,Mismatch mismatch){
        public Result {runs=List.copyOf(runs);}
        public boolean equal(){return mismatch==null;}
    }
    private record Center(ChunkPos pos,FreshStockLighting.Storage full){}
    private record GeneratedGroup(List<Center> centers,boolean sharedFeatures,int sharedTerrainSteps,int structureProofs,int adaptedBases,int verifiedStructureBases){}
    /** Package-private verification seam: the completed physical run, while
     * still private, before its comparison/cleanup. The public CLI uses no probe. */
    @FunctionalInterface interface Witness {
        void inspect(Done run,Path folder,Map<ChunkPos,List<CompoundTag>> entities)throws IOException;
    }
    record SavedRun(Path folder,Done done,Map<ChunkPos,List<CompoundTag>> entities,
                            Map<ChunkPos,Map<Integer,PoiChunkData.Section>> pois){}
    private static final Comparator<ChunkPos> REGION_SCAN=Comparator.comparingInt(ChunkPos::regionZ)
            .thenComparingInt(ChunkPos::regionX).thenComparingInt(ChunkPos::regionIndex);

    public static List<Run> runs(List<Integer> widths){
        if(widths==null||widths.isEmpty()||widths.size()>MAX_WIDTHS
                ||widths.stream().anyMatch(n->n==null||n<1||n>MAX_WORKERS))
            throw new IllegalArgumentException("give 1..8 worker counts, each 1..256");
        var result=new ArrayList<Run>();
        for(int n:widths)result.add(new Run(n,false));
        result.add(new Run(widths.getLast(),true));return List.copyOf(result);
    }
    static List<ChunkPos> plan(Area requested){
        Area area=requested==null?StockGeneratorRenderer.HERE:requested;
        int x1=area.x1()>>4,x2=area.x2()>>4,z1=area.z1()>>4,z2=area.z2()>>4;
        long n=((long)x2-x1+1)*((long)z2-z1+1);
        if(n>MAX_CHUNKS)throw new IllegalArgumentException("that takes "+n+" chunks, and the most is "+MAX_CHUNKS+". Use a smaller --area");
        var out=new ArrayList<ChunkPos>((int)n);
        for(int z=z1;z<=z2;z++)for(int x=x1;x<=x2;x++)out.add(new ChunkPos(x,z));
        return List.copyOf(out);
    }
    static List<ChunkPos> scanOrder(List<ChunkPos> positions){
        return positions.stream().sorted(REGION_SCAN).toList();
    }
    public static Result check(StockGeneratorRenderer.Inputs inputs,long seed,String dimension,
                               Area area,List<Integer> widths)throws IOException{
        return check(inputs,seed,dimension,area,widths,ignored->{});
    }
    public static Result check(StockGeneratorRenderer.Inputs inputs,long seed,String dimension,
                               Area area,List<Integer> widths,Consumer<String> progress)throws IOException{
        return check(inputs,seed,dimension,area,widths,progress,(run,folder,entities)->{});
    }
    static Result check(StockGeneratorRenderer.Inputs inputs,long seed,String dimension,
                        Area area,List<Integer> widths,Consumer<String> progress,Witness witness)throws IOException{
        Objects.requireNonNull(inputs);Objects.requireNonNull(progress);Objects.requireNonNull(witness);
        var jobs=runs(widths);var requested=plan(area);String selected=ClimateRouter.qualified(dimension);
        if(!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(selected))
            throw new IllegalArgumentException("there's no stock dimension "+selected);
        var scan=scanOrder(requested);
        // One checked immutable stock catalog per invocation. Each worker
        // owns its own template decoder cache and ordinary generator.
        var factory=new OfflineStockGenerationFactory(inputs,seed,selected);
        try(var scope=OfflineGenerationScope.open("calcite-check-generator-")){
            var temp=scope.folder();
            var reports=new ArrayList<Done>();SavedRun first=null;
            for(int i=0;i<jobs.size();i++){
                OfflineGenerationScope.checkCanceled();
                var run=jobs.get(i);var order=run.reversed()?requested.reversed():requested;
                progress.accept("Checking "+requested.size()+" chunk(s) with "+run.workers()+" worker(s)"+(run.reversed()?", reverse order":""));
                var generated=make(factory,Files.createDirectory(temp.resolve("run-"+(i+1))),run,order,progress);
                reports.add(generated.done());
                witness.inspect(generated.done(),generated.folder(),generated.entities());
                OfflineGenerationScope.checkCanceled();
                if(first==null){first=generated;continue;}
                var difference=compare(first,generated,scan);
                OfflineGenerationScope.checkCanceled();
                if(difference!=null)return new Result(requested.size(),reports,difference);
                OfflineGenerationScope.delete(generated.folder());
            }
            OfflineGenerationScope.checkCanceled();
            return new Result(requested.size(),reports,null);
        }
    }
    private static SavedRun make(OfflineStockGenerationFactory factory,Path region,Run run,List<ChunkPos> order,Consumer<String> progress)throws IOException{
        int active=Math.min(run.workers(),order.size());
        var pool=Executors.newFixedThreadPool(active,Thread.ofPlatform().name("calcite-check-worker-",0).factory());
        var local=new ThreadLocal<StockWorldGeneration>();
        var work=new ExecutorCompletionService<GeneratedGroup>(pool);
        var working=new AtomicInteger();var peak=new AtomicInteger();
        var entities=new HashMap<ChunkPos,List<CompoundTag>>();
        var pois=new HashMap<ChunkPos,Map<Integer,PoiChunkData.Section>>();
        long last=System.nanoTime();int made=0,sharedPairs=0,sharedTerrainPairs=0,sharedGeneratedTerrain=0,sharedStructureProofs=0,sharedAdaptedBases=0,verifiedStructureBases=0,sharedSquares=0,sharedTerrainSquares=0,peakOutstanding=0,regionOpens=0;
        // Native requests batches of up to 1024. Only this thread owns the
        // private Anvil directories; workers hand completed immutable documents
        // back, so adjacent writes cannot race at a region header.
        try(pool){
            try{
                for(int at=0;at<order.size();at+=BATCH){
                    OfflineGenerationScope.checkCanceled();
                    int end=Math.min(order.size(),at+BATCH);
                    // Use a compact requested square (or adjacent pair) only when
                    // the batch still supplies every requested worker. Non-adjacent
                    // row jumps and positive stock
                    // structure/feature owners retain independent mutable cuts
                    // and may reuse only their proven immutable bases.
                    boolean pairJobs=active<=8&&end-at>=2*active;
                    boolean squareJobs=active<=4&&end-at>=4*active;
                    // Native 1024-position batches, but only two groups per
                    // active worker may be queued/running/completed and not
                    // physically published. Slow saving cannot retain all
                    // finished FULL documents in the completion queue.
                    int j=at,inFlight=0,window=Math.min(end-at,2*active);
                    try(var writer=new ScratchRegions(region)){
                        while(j<end||inFlight!=0){
                            while(j<end&&inFlight<window){
                                OfflineGenerationScope.checkCanceled();
                                var first=order.get(j++);
                                var group=List.of(first);
                                if(squareJobs&&j+3<=end&&FeatureDependencyPlan.compactSquare(order.subList(j-1,j+3))){
                                    group=List.copyOf(order.subList(j-1,j+3));j+=3;
                                }else if(pairJobs&&j<end){
                                    var next=order.get(j);
                                    if(Math.abs((long)first.x()-next.x())+Math.abs((long)first.z()-next.z())==1){
                                        group=List.of(first,next);j++;
                                    }
                                }
                                final var positions=group;
                                work.submit(()->{
                                    peak.accumulateAndGet(working.incrementAndGet(),Math::max);
                                    try{
                                        var owner=local.get();
                                        if(owner==null){owner=factory.open();local.set(owner);}
                                        return generateGroup(owner,positions);
                                    }finally{working.decrementAndGet();}
                                });
                                peakOutstanding=Math.max(peakOutstanding,++inFlight);
                            }
                            var group=work.take().get();inFlight--;
                            if(group.centers().size()==4){
                                if(group.sharedFeatures())sharedSquares++;
                                else if(group.sharedTerrainSteps()>0)sharedTerrainSquares++;
                            }else if(group.sharedFeatures())sharedPairs++;
                            else if(group.sharedTerrainSteps()>0)sharedTerrainPairs++;
                            sharedGeneratedTerrain+=group.sharedTerrainSteps();
                            sharedStructureProofs+=group.structureProofs();sharedAdaptedBases+=group.adaptedBases();
                            verifiedStructureBases+=group.verifiedStructureBases();
                            for(var result:group.centers()){
                                OfflineGenerationScope.checkCanceled();
                                var pos=result.pos();var full=result.full();
                                writer.append(pos,full.document());
                                if(!full.entities().isEmpty())entities.put(pos,full.entities());
                                if(!full.pois().isEmpty())pois.put(pos,full.pois());
                                made++;
                                long now=System.nanoTime();
                                if(now-last>=PROGRESS_NANOS){progress.accept("Checked generation: "+made+"/"+order.size()+" chunks saved");last=now;}
                            }
                        }
                        regionOpens+=writer.opens;
                    } // native batch flush/close before any next-batch publication
                }
            }catch(InterruptedException interrupted){
                pool.shutdownNow();Thread.currentThread().interrupt();throw new IOException("generator check interrupted",interrupted);
            }catch(ExecutionException failed){
                pool.shutdownNow();throw new IOException("generator check worker failed: "+failed.getCause(),failed.getCause());
            }catch(IOException|RuntimeException failed){
                pool.shutdownNow();throw failed;
            }
        }
        OfflineGenerationScope.checkCanceled();
        if(made!=order.size())throw new IOException("generator check did not save every chunk");
        return new SavedRun(region,new Done(run,made,peak.get(),sharedPairs,sharedTerrainPairs,sharedGeneratedTerrain,sharedStructureProofs,sharedAdaptedBases,verifiedStructureBases,sharedSquares,sharedTerrainSquares,peakOutstanding,regionOpens),Map.copyOf(entities),Map.copyOf(pois));
    }
    private static GeneratedGroup generateGroup(StockWorldGeneration owner,List<ChunkPos> positions)throws IOException{
        var results=new ArrayList<Center>();
        if(positions.size()==2||positions.size()==4){
            var shared=positions.size()==4?owner.detachedSquare(positions):owner.detachedPair(positions);
            if(shared.isPresent()){
                var pair=shared.orElseThrow();var bodies=pair.bodies();
                for(var center:positions)results.add(new Center(center,Objects.requireNonNull(bodies.get(center))));
                return new GeneratedGroup(List.copyOf(results),pair.sharedFeatures(),pair.terrainSteps(),pair.provedStructureBases(),pair.adaptedBases(),pair.verifiedStructureBases());
            }
        }
        for(var position:positions)results.add(generate(owner,position));
        return new GeneratedGroup(List.copyOf(results),false,0,0,0,0);
    }

    private static Center generate(StockWorldGeneration owner,ChunkPos pos)throws IOException{
        var cohort=owner.begin(pos);
        while(true){
            if(Thread.currentThread().isInterrupted())throw new IOException("generation canceled at "+pos);
            if(!cohort.advance())break;
        }
        var columns=cohort.take().orElseThrow(()->new IOException("chunk generation did not complete at "+pos));
        if(!cohort.lateDecorations().isEmpty())throw new IOException("fresh checker unexpectedly prepared late saved writes");
        var full=FreshStockLighting.finishStorage(pos,columns,owner.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        return new Center(pos,full);
    }
    static Mismatch compare(SavedRun first,SavedRun now,List<ChunkPos> ordered)throws IOException{
        // The native first differing chunk is region north/west, then slot
        // order within that region, not whatever worker returned first.
        for(int at=0;at<ordered.size();){
            OfflineGenerationScope.checkCanceled();
            var start=ordered.get(at);int rx=start.regionX(),rz=start.regionZ();int end=at+1;
            while(end<ordered.size()&&ordered.get(end).regionX()==rx&&ordered.get(end).regionZ()==rz)end++;
            try(var a=AnvilRegionFile.openReadOnly(first.folder(),rx,rz);
                var b=AnvilRegionFile.openReadOnly(now.folder(),rx,rz)){
                if(!a.diagnostics().isEmpty()||!b.diagnostics().isEmpty())throw new IOException("unreadable checker region "+rx+","+rz);
                for(int i=at;i<end;i++){
                    OfflineGenerationScope.checkCanceled();
                    var pos=ordered.get(i);
                    byte[] was=a.read(pos).orElseThrow(()->new IOException("missing checker chunk "+pos));
                    byte[] is=b.read(pos).orElseThrow(()->new IOException("missing checker chunk "+pos));
                    var difference=GeneratorChunkDifference.differenceSaved(pos,was,is);
                    if(difference.isPresent())return mismatch(pos,first,now,difference.orElseThrow());
                    if(!GeneratorChunkDifference.entities(first.entities().getOrDefault(pos,List.of()),now.entities().getOrDefault(pos,List.of())))
                        return mismatch(pos,first,now,GeneratorChunkDifference.Difference.parts(List.of("entities")));
                    // Additional Java-side POI check; native render.compare does
                    // not compare POI sidecars in its generation checker.
                    if(!first.pois().getOrDefault(pos,Map.of()).equals(now.pois().getOrDefault(pos,Map.of())))
                        return mismatch(pos,first,now,GeneratorChunkDifference.Difference.parts(List.of("pois")));
                }
            }
            at=end;
        }
        return null;
    }
    private static Mismatch mismatch(ChunkPos pos,SavedRun first,SavedRun now,GeneratorChunkDifference.Difference d){
        return new Mismatch(pos,first.done().run(),now.done().run(),d.at(),d.kind().name().toLowerCase(Locale.ROOT),
                d.before(),d.after(),d.parts());
    }
}
