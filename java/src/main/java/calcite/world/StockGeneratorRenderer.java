package calcite.world;

// Detached stock subset of Calcite CAL-2493, render/generate.calx and render/generator.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.Camera;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Standalone stock generator pictures, using the ordinary fresh stock generation owner. */
public final class StockGeneratorRenderer {
    public static final Area HERE=new Area(-256,-256,255,255);
    private static final int MOST_CHUNKS=262144,MOST_PIXELS=67108864;
    private StockGeneratorRenderer(){}
    /** Same verified local exports the stock server accepts, never a download or live plugin. */
    public record Inputs(Path surfaces,Path carvers,Path features,Path structures,Path vanillaBundle) {
        public Inputs {Objects.requireNonNull(surfaces);Objects.requireNonNull(carvers);Objects.requireNonNull(features);Objects.requireNonNull(structures);Objects.requireNonNull(vanillaBundle);}
        public static Inputs in(Path dir){return new Inputs(dir.resolve("surface.json.gz"),dir.resolve("carvers.json.gz"),
                dir.resolve("features.gz"),dir.resolve("structures.json.gz"),dir.resolve("server-26.4.1.jar"));}
    }
    /** Actual private owner work, including any separately requested outside starts. */
    public record GenerationReceipt(int centers,int sharedFeaturePairs,int sharedTerrainPairs,int sharedGeneratedTerrain,
                                    int structureProofs,int adaptedBases,int verifiedStructureProofs,
                                    int sharedFeatureSquares,int sharedTerrainSquares,int peakActive) {
        public GenerationReceipt(int centers,int sharedFeaturePairs,int sharedTerrainPairs,int sharedGeneratedTerrain,
                                 int structureProofs,int adaptedBases,int verifiedStructureProofs,int sharedFeatureSquares,int sharedTerrainSquares){
            this(centers,sharedFeaturePairs,sharedTerrainPairs,sharedGeneratedTerrain,structureProofs,adaptedBases,verifiedStructureProofs,
                    sharedFeatureSquares,sharedTerrainSquares,0);
        }
        public GenerationReceipt(int centers,int sharedFeaturePairs,int sharedTerrainPairs,int sharedGeneratedTerrain,
                                 int structureProofs,int adaptedBases,int verifiedStructureProofs){
            this(centers,sharedFeaturePairs,sharedTerrainPairs,sharedGeneratedTerrain,structureProofs,adaptedBases,
                    verifiedStructureProofs,0,0);
        }
    }
    public record Drawn(BufferedImage image,Area area,Cut cut,int chunks,int requested,GenerationReceipt generation){
        public Drawn(BufferedImage image,Area area,Cut cut,int chunks,int requested){
            this(image,area,cut,chunks,requested,new GenerationReceipt(requested,0,0,0,0,0,0));
        }
    }
    public record DensityDrawn(BufferedImage image,float least,float most,Area area,Cut cut,int y){}
    private static HeightRange stockHeights(String dimension){
        return switch(dimension){
            case "minecraft:overworld"->new HeightRange(-64,319);
            case "minecraft:the_nether","minecraft:the_end"->new HeightRange(0,255);
            default->throw new IllegalArgumentException("there's no stock dimension "+dimension);
        };
    }
    private static void scale(int scale){if(scale<1||scale>1024)throw new IllegalArgumentException("scale must be 1..1024");}
    private static void fits(long w,long h){if(w<1||h<1||w>MOST_PIXELS||h>MOST_PIXELS||w*h>MOST_PIXELS)
        throw new IllegalArgumentException("picture of "+w+" × "+h+" exceeds "+MOST_PIXELS+" pixels");}
    private static void count(long n){if(n>MOST_CHUNKS)throw new IllegalArgumentException("that takes "+n+" chunks, and the most is "+MOST_CHUNKS);}
    private static List<Integer> axis(int start,int width,int scale,boolean northern){
        var values=new LinkedHashSet<Integer>();
        for(int p=0;p<width;p++){
            int at=start+p*scale;
            if(northern&&(at&15)==0)values.add((at-1)>>4);
            values.add(at>>4);
            count(values.size());
        }
        return List.copyOf(values);
    }
    /** Exact sampled output chunks; a block map additionally reads the immediate north row
     * where a sampled column starts a chunk. A slice asks only its sampled line's chunks. */
    static List<ChunkPos> plan(View view,Area area,Cut cut,int scale){
        scale(scale);
        if(cut!=null){
            if(view==View.HEIGHTS)throw new IllegalArgumentException("--view heights can't be used with --slice");
            fits(cut.width(scale),cut.height(scale));
            var positions=new ArrayList<ChunkPos>();
            var sampled=new SliceSampling(cut.line(),scale);
            var runs=sampled.chunks(0,sampled.width);
            while(runs.hasNext()){
                positions.add(runs.next().chunk());count(positions.size());
            }
            return List.copyOf(positions);
        }
        int w=area.width(scale),h=area.height(scale);
        fits(w,h);
        // Native validates this lower-cost preflight before generation/packing.
        count((long)Math.min(w,(area.x2()>>4)-(area.x1()>>4)+1)*Math.min(h,(area.z2()>>4)-(area.z1()>>4)+1));
        var xs=axis(area.x1(),w,scale,false);var zs=axis(area.z1(),h,scale,view==View.BLOCKS);
        count((long)xs.size()*zs.size());
        var positions=new ArrayList<ChunkPos>(xs.size()*zs.size());
        for(int z:zs)for(int x:xs)positions.add(new ChunkPos(x,z));
        positions.sort(Comparator.comparingInt(ChunkPos::regionZ).thenComparingInt(ChunkPos::regionX).thenComparingInt(ChunkPos::regionIndex));
        return List.copyOf(positions);
    }
    /** Native scene reads all chunks of its area, not a map's sampled rows. */
    static List<ChunkPos> scenePositions(Area area){return scenePositions(area,4096);}
    /** Native generation checks the search area's generation limit, then the
     * selected box's separate scene limit. This is not a 262144-chunk scene. */
    static List<ChunkPos> structureSearchPositions(Area area){return scenePositions(area,MOST_CHUNKS);}
    private static List<ChunkPos> scenePositions(Area area,int limit){
        int x1=area.x1()>>4,x2=area.x2()>>4,z1=area.z1()>>4,z2=area.z2()>>4;
        long count=((long)x2-x1+1)*((long)z2-z1+1);
        if(count>limit)throw new IllegalArgumentException("that takes "+count+" chunks, and the most is "+limit+". Use a smaller --area");
        var positions=new ArrayList<ChunkPos>((int)count);
        for(int z=z1;z<=z2;z++)for(int x=x1;x<=x2;x++)positions.add(new ChunkPos(x,z));
        positions.sort(Comparator.comparingInt(ChunkPos::regionZ).thenComparingInt(ChunkPos::regionX).thenComparingInt(ChunkPos::regionIndex));
        return List.copyOf(positions);
    }
    /** Generate each requested fresh center with its independent ordinary dependency cohort,
     * light and persist the terrain into a disposable region folder, then use the saved renderer.
     * No active world, plugin loader, sockets or player sessions. */
    public static Drawn render(Inputs in,long seed,String dimension,View view,Area area,Line line,HeightRange y,int scale)throws IOException{
        return render(in,seed,dimension,view,area,line,y,scale,null);
    }
    public static Drawn render(Inputs in,long seed,String dimension,View view,Area area,Line line,HeightRange y,int scale,RenderBlockFilter filter)throws IOException{
        return render(in,seed,dimension,view,area,line,y,scale,filter,true,null);
    }
    /** Private comparison seam: identical real generation and scratch saves,
     * optionally force the former independent owner and observe publication order. */
    static Drawn render(Inputs in,long seed,String dimension,View view,Area area,Line line,HeightRange y,int scale,RenderBlockFilter filter,
                        boolean shared,java.util.function.Consumer<ChunkPos> witness)throws IOException{
        return render(in,seed,dimension,view,area,line,y,scale,filter,shared,witness,autoWorkers());
    }
    static Drawn render(Inputs in,long seed,String dimension,View view,Area area,Line line,HeightRange y,int scale,RenderBlockFilter filter,
                        boolean shared,java.util.function.Consumer<ChunkPos> witness,int workers)throws IOException{
        Objects.requireNonNull(in);Objects.requireNonNull(view);
        dimension=ClimateRouter.qualified(dimension);
        var heights=stockHeights(dimension);scale(scale);
        if(line!=null&&area!=null)throw new IllegalArgumentException("--area can't be used with --slice");
        if(line==null&&y!=null)throw new IllegalArgumentException("--y only goes with --slice");
        var cut=line==null?null:new Cut(line,y==null?heights:y);
        if(cut!=null&&!cut.heights().meets(heights))throw new IllegalArgumentException(dimension+" has no blocks at the requested heights");
        Area map=area==null?HERE:area;
        var positions=plan(view,map,cut,scale);
        final String selected=dimension;
        return generated(in,seed,selected,heights,positions,false,shared,witness,workers,ground->{
            Path region=ground.region;
            if(cut!=null){
                var drawn=SavedMapRenderer.drawSlice(region,selected,view,line,cut.heights(),scale,filter);
                if(drawn.chunks()==0||drawn.unreadable()!=0||drawn.newer()!=0)throw new IOException("generated slice could not be read");
                return new Drawn(drawn.image(),null,drawn.cut(),drawn.chunks(),positions.size(),ground.receipt());
            }
            var drawn=SavedMapRenderer.draw(region,selected,view,map,scale,filter);
            if(drawn.chunks()==0||drawn.unreadable()!=0||drawn.newer()!=0)throw new IOException("generated map could not be read");
            return new Drawn(drawn.image(),drawn.area(),null,drawn.chunks(),positions.size(),ground.receipt());
        });
    }

    /** CAL-2498: the same temporary stock generation owner supplies an ordinary saved 3D scene. */
    public static SavedSceneRenderer.Drawn renderScene(Inputs in,long seed,String dimension,View view,Area area,
                                                       HeightRange y,Camera camera,int width,int height)throws IOException{
        return renderScene(in,seed,dimension,view,area,y,camera,width,height,null);
    }
    public static SavedSceneRenderer.Drawn renderScene(Inputs in,long seed,String dimension,View view,Area area,
                                                       HeightRange y,Camera camera,int width,int height,RenderBlockFilter filter)throws IOException{
        return renderScene(in,seed,dimension,view,area,y,camera,width,height,filter,false,null).drawn();
    }

    /** Actual generated scene and (when asked for) selected generated start. */
    public record SceneDrawn(SavedSceneRenderer.Drawn drawn,SavedSceneRenderer.Selection selection,GenerationReceipt generation){
        public SceneDrawn(SavedSceneRenderer.Drawn drawn,SavedSceneRenderer.Selection selection){
            this(drawn,selection,new GenerationReceipt(drawn.chunks(),0,0,0,0,0,0));
        }
    }
    public static SceneDrawn renderScene(Inputs in,long seed,String dimension,View view,Area area,
                                        HeightRange y,Camera camera,int width,int height,RenderBlockFilter filter,
                                        boolean boxes,String structure)throws IOException{
        return renderScene(in,seed,dimension,view,area,y,camera,width,height,filter,boxes,structure,true,null);
    }
    static SceneDrawn renderScene(Inputs in,long seed,String dimension,View view,Area area,
                                        HeightRange y,Camera camera,int width,int height,RenderBlockFilter filter,
                                        boolean boxes,String structure,boolean shared,java.util.function.Consumer<ChunkPos> witness)throws IOException{
        Objects.requireNonNull(in);Objects.requireNonNull(camera);Objects.requireNonNull(view);
        String selected=ClimateRouter.qualified(dimension);
        var heights=stockHeights(selected);
        SavedSceneRenderer.size(width,height);
        Area map=area==null?HERE:area;
        final String id=structure==null?null:SavedSceneRenderer.structureId(structure);
        var positions=id==null?scenePositions(map):structureSearchPositions(map);
        if(y!=null&&!y.meets(heights))throw new IllegalArgumentException(selected+" has no blocks at the requested heights");
        return generated(in,seed,selected,heights,positions,boxes,shared,witness,autoWorkers(),ground->{
            Area drawArea=map;
            HeightRange drawRange=y;
            List<ChunkPos> drawing=positions;
            SavedSceneRenderer.Selection selection=null;
            if(id!=null){
                // Native placed()/structure_in() searches starts in the original
                // area only, before requesting terrain from the selected whole box.
                selection=SavedSceneRenderer.select(ground.region,selected,map,id);
                if(selection.box()==null)throw new IOException("there's no structure "+selection.id()+" in this area"
                        +(selection.available().isEmpty()?"":"; found "+String.join(", ",selection.available())));
                drawArea=selection.area();if(drawRange==null)drawRange=selection.heights();
                drawing=scenePositions(drawArea);
                ground.make(drawing);
            }
            if(boxes)ground.makeReferencedOwners(drawing);
            var drawn=SavedSceneRenderer.draw(ground.region,selected,view,drawArea,drawRange,camera,width,height,filter,boxes);
            if(drawn.chunks()!=drawing.size()||drawn.unreadable()!=0||drawn.newer()!=0)
                throw new IOException("generated 3D scene could not be read completely");
            return new SceneDrawn(drawn,selection,ground.receipt());
        });
    }

    @FunctionalInterface private interface PrivatePicture<T>{T draw(PrivateGround ground)throws IOException;}
    private static <T> T generated(Inputs in,long seed,String dimension,HeightRange heights,List<ChunkPos> positions,
                                   boolean retainReferences,boolean shared,java.util.function.Consumer<ChunkPos> witness,int workers,
                                   PrivatePicture<T> picture)throws IOException{
        if(workers<1||workers>4)throw new IllegalArgumentException("offline renderer workers must be 1..4");
        var factory=new OfflineStockGenerationFactory(in,seed,dimension);
        var generator=factory.open();
        var level=generator.level();
        if(level.minY()!=heights.low()||level.topExclusive()-1!=heights.high())throw new IOException("stock generator height differs from pinned bounds");
        try(var scope=OfflineGenerationScope.open("calcite-render-generator-");
            var ground=new PrivateGround(Files.createDirectories(scope.folder().resolve("region")),generator,factory,workers,
                    retainReferences,shared,witness)){
            ground.make(positions);
            OfflineGenerationScope.checkCanceled();
            var drawn=picture.draw(ground);
            OfflineGenerationScope.checkCanceled();
            return drawn;
        }
    }

    /** Native fresh.start workers=0 uses the server's automatic chunk workers.
     * Keep worker-local mutable terrain bounded by the process memory budget. */
    private static int autoWorkers(){
        return (int)Math.max(1,Math.min(4,Math.min(Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory()/(256L<<20))));
    }

    /** One disposable Grown-like owner. Asking for a chunk twice does not
     * regenerate it or pass private saves into the ordinary fresh-cohort input. */
    private static final class PrivateGround implements AutoCloseable {
        final Path region;
        private final StockWorldGeneration generator;
        private final OfflineStockGenerationFactory factory;
        private final Set<ChunkPos> made=new HashSet<>();
        private final Map<ChunkPos,List<SceneStructureIndex.Reference>> refs;
        private final boolean shared;
        private final java.util.function.Consumer<ChunkPos> witness;
        private final int workers;
        private java.util.concurrent.ExecutorService pool;
        private final ThreadLocal<StockWorldGeneration> local=new ThreadLocal<>();
        private final java.util.concurrent.atomic.AtomicInteger working=new java.util.concurrent.atomic.AtomicInteger(),peak=new java.util.concurrent.atomic.AtomicInteger();
        private int sharedFeatures,sharedTerrain,terrainSteps,proofs,adapted,verified,featureSquares,terrainSquares;
        PrivateGround(Path region,StockWorldGeneration generator,OfflineStockGenerationFactory factory,int workers,
                      boolean retainReferences,boolean shared,java.util.function.Consumer<ChunkPos> witness){
            this.region=region;this.generator=generator;this.factory=factory;this.workers=workers;
            this.shared=shared;this.witness=witness;
            refs=retainReferences?new HashMap<>():null;
        }
        GenerationReceipt receipt(){return new GenerationReceipt(made.size(),sharedFeatures,sharedTerrain,terrainSteps,
                proofs,adapted,verified,featureSquares,terrainSquares,peak.get());}

        private record Made(List<ChunkPos> positions,Map<ChunkPos,FreshStockLighting.Storage> bodies,
                            StockWorldGeneration.DetachedGroup shared){}
        private record Pending(List<ChunkPos> positions,java.util.concurrent.Future<Made> result){}

        void make(Collection<ChunkPos> positions)throws IOException{
            // Native requested order determines grouping and ownership. At
            // most one detached result per worker may be pending. The owner
            // alone publishes each exact region chunk in original order.
            var ordered=positions.iterator();
            var queued=new ArrayList<ChunkPos>(4);
            var reserved=new HashSet<ChunkPos>();
            var pending=new ArrayDeque<Pending>();
            final int limit=shared?4:1;
            try{
                for(;;){
                    OfflineGenerationScope.checkCanceled();
                    while(pending.size()<workers){
                        while(queued.size()<limit&&ordered.hasNext()){
                            var next=ordered.next();
                            if(!made.contains(next)&&!reserved.contains(next)&&!queued.contains(next))queued.add(next);
                        }
                        if(queued.isEmpty())break;
                        int size=1;
                        if(shared&&FeatureDependencyPlan.compactSquare(queued))size=4;
                        else if(shared&&queued.size()>=2){
                            var a=queued.get(0);var b=queued.get(1);
                            if(Math.abs((long)a.x()-b.x())+Math.abs((long)a.z()-b.z())==1)size=2;
                        }
                        var group=List.copyOf(queued.subList(0,size));
                        queued.subList(0,size).clear();reserved.addAll(group);
                        if(workers==1){publish(generateGroup(generator,group));reserved.removeAll(group);continue;}
                        if(pool==null)pool=java.util.concurrent.Executors.newFixedThreadPool(workers,
                                Thread.ofPlatform().name("calcite-render-worker-",0).factory());
                        var receipt=pool.submit(()->{
                            var owner=local.get();
                            if(owner==null){owner=factory.open();local.set(owner);}
                            return generateGroup(owner,group);
                        });
                        pending.addLast(new Pending(group,receipt));
                    }
                    if(pending.isEmpty())return;
                    var next=pending.removeFirst();
                    publish(next.result.get());reserved.removeAll(next.positions);
                }
            }catch(InterruptedException stop){
                if(pool!=null)pool.shutdownNow();
                Thread.currentThread().interrupt();throw new java.io.InterruptedIOException("render generation interrupted");
            }catch(java.util.concurrent.ExecutionException failed){
                if(pool!=null)pool.shutdownNow();
                throw new IOException("render generation worker failed",failed.getCause());
            }catch(IOException|RuntimeException|Error failed){
                if(pool!=null)pool.shutdownNow();throw failed;
            }
        }
        private Made generateGroup(StockWorldGeneration owner,List<ChunkPos> positions)throws IOException{
            peak.accumulateAndGet(working.incrementAndGet(),Math::max);
            try{
                if(positions.size()>1){
                    var admitted=positions.size()==4?owner.detachedSquare(positions):owner.detachedPair(positions);
                    if(admitted.isPresent()){
                        var cut=admitted.orElseThrow();return new Made(positions,cut.bodies(),cut);
                    }
                }
                var bodies=new LinkedHashMap<ChunkPos,FreshStockLighting.Storage>();
                for(var pos:positions)bodies.put(pos,generate(owner,pos));
                return new Made(positions,Map.copyOf(bodies),null);
            }finally{working.decrementAndGet();}
        }
        private void publish(Made result)throws IOException{
            for(var pos:result.positions)store(pos,Objects.requireNonNull(result.bodies.get(pos)));
            var cut=result.shared;
            if(cut==null)return;
            if(result.positions.size()==4){if(cut.sharedFeatures())featureSquares++;else terrainSquares++;}
            else if(cut.sharedFeatures())sharedFeatures++;else sharedTerrain++;
            terrainSteps+=cut.terrainSteps();proofs+=cut.provedStructureBases();
            adapted+=cut.adaptedBases();verified+=cut.verifiedStructureBases();
        }
        private FreshStockLighting.Storage generate(StockWorldGeneration owner,ChunkPos pos)throws IOException{
            var cohort=owner.begin(pos);
            for(;;){
                if(Thread.currentThread().isInterrupted())throw new IOException("render generation canceled at "+pos);
                if(!cohort.advance())break;
            }
            var decorated=cohort.take().orElseThrow(()->new IOException("chunk generation did not complete at "+pos));
            if(!cohort.lateDecorations().isEmpty())throw new IOException("fresh generator unexpectedly prepared late saved writes");
            return FreshStockLighting.finishStorage(pos,decorated,owner.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        }
        @Override public void close(){
            if(pool!=null)pool.close(); // drain all private workers before scratch scope deletes the files
        }
        private void store(ChunkPos pos,FreshStockLighting.Storage full)throws IOException{
            OfflineGenerationScope.checkCanceled();
            if(!pos.equals(full.document().position())||made.contains(pos))
                throw new IOException("unexpected scratch generation body "+pos);
            try(var file=AnvilRegionFile.open(region,pos.regionX(),pos.regionZ(),true)){
                if(!file.diagnostics().isEmpty()||file.hasChunk(pos))throw new IOException("unexpected scratch Anvil slot "+pos);
                full.document().writeTo(file,AnvilCompression.DEFLATE,0);
            }
            made.add(pos);
            if(refs!=null)refs.put(pos,SceneStructureIndex.read(pos,full.document().tag().children().get("structures")).refs());
            if(witness!=null)witness.accept(pos);
            OfflineGenerationScope.checkCanceled();
        }
        void makeReferencedOwners(List<ChunkPos> drawing)throws IOException{
            // Native read(scene) collects refs from finished drawing chunks only,
            // then opens outside owners. It does not visit the owners' references
            // recursively or draw their outside terrain. SceneStructureIndex has
            // already discarded self and references more than 8 chunks away.
            // A previously made outside owner still participates in
            // native grouping; make() skips its work without reordering
            // the other genuinely requested outside bodies.
            make(SceneStructureIndex.referencedOutside(drawing,refs));
        }
    }

    // The six names are the literal roots in the verified 26.4.1 Overworld
    // noise_router. Use point-mode sampling, rather than terrain volume interpolation.
    private static int field(String function){
        return switch(ClimateRouter.qualified(function)){
            case "minecraft:overworld/temperature"->0;
            case "minecraft:overworld/vegetation"->1;
            case "minecraft:overworld/continents"->2;
            case "minecraft:overworld/erosion"->3;
            case "minecraft:overworld/depth"->4;
            case "minecraft:overworld/ridges"->5;
            default->throw new IllegalArgumentException("density function outside the pinned Overworld roots: "+function+" (use --assets DIR for named stock functions)");
        };
    }
    static int densityColor(float v,float farthest){
        if(Float.isNaN(v))return 0;
        int part=(int)(Math.min(Math.abs(v),farthest)/farthest*1000f+0.5f);
        return 0xff000000|SavedMapColors.between(0xf7f7f7,v<0?0x174a8c:0x7a3e0a,part,1000);
    }
    /** Asset-free compatibility for the six existing stock Overworld roots. */
    public static DensityDrawn density(long seed,String dimension,String function,Area area,Line line,HeightRange y,int scale){
        if(!ClimateRouter.qualified(dimension).equals("minecraft:overworld"))
            throw new IllegalArgumentException("density render is limited to the pinned Overworld graph without --assets");
        int field=field(function);
        var layout=densityLayout("minecraft:overworld",area,line,y,scale);
        var graph=new ClimateRouter("minecraft:overworld",seed);
        return densityPicture(layout,()->{
            var ctx=graph.context();
            return (x,atY,z)->graph.terrainValue(ctx,field,x,atY,z,false);
        },densityWorkers(layout));
    }

    /** CAL-2493: any named function actually present in the authenticated
     * local stock data. Use the selected dimension's noise settings and the
     * point (not terrain volume, blend, keyed/custom or plugin) compiler. */
    public static DensityDrawn density(Path verifiedVanillaBundle,long seed,String dimension,String function,
                                       Area area,Line line,HeightRange y,int scale)throws IOException{
        String selected=ClimateRouter.qualified(dimension);
        var layout=densityLayout(selected,area,line,y,scale);
        String preset=switch(selected){
            case "minecraft:overworld"->"minecraft:overworld";
            case "minecraft:the_nether"->"minecraft:nether";
            case "minecraft:the_end"->"minecraft:end";
            default->throw new IllegalArgumentException("there's no stock dimension "+selected);
        };
        var assets=EnvironmentAssets.load(verifiedVanillaBundle,false,true).stockDensity();
        return namedDensity(assets,seed,preset,function,layout,densityWorkers(layout));
    }

    /** Native point-mode sampling uses an uncached context for each row. Java's
     * compiled graph may own scratch, so each private worker gets its own graph;
     * no mutable graph or volume context is shared between row owners. */
    static DensityDrawn density(StockDensityAssets assets,long seed,String dimension,String function,
                                 Area area,Line line,HeightRange y,int scale,int workers){
        String selected=ClimateRouter.qualified(dimension);
        var layout=densityLayout(selected,area,line,y,scale);
        String preset=switch(selected){
            case "minecraft:overworld"->"minecraft:overworld";
            case "minecraft:the_nether"->"minecraft:nether";
            case "minecraft:the_end"->"minecraft:end";
            default->throw new IllegalArgumentException("there's no stock dimension "+selected);
        };
        return namedDensity(assets,seed,preset,function,layout,workers);
    }
    private static DensityDrawn namedDensity(StockDensityAssets assets,long seed,String preset,String function,
                                              DensityLayout layout,int workers){
        // Compile and validate before creating any worker; transfer this first
        // immutable point graph to one owner and seed the others independently.
        var initial=new java.util.concurrent.atomic.AtomicReference<>(assets.compilePoint(preset,function,seed).sample());
        var graphs=ThreadLocal.withInitial(()->{
            var first=initial.getAndSet(null);
            return first!=null?first:assets.compilePoint(preset,function,seed).sample();
        });
        try{return densityPicture(layout,graphs::get,workers);}
        finally{graphs.remove();}
    }
    private static int densityWorkers(DensityLayout layout){
        return Math.min(4,SceneBands.workers(layout.width,layout.height,false));
    }

    private record DensityLayout(Area map,Cut cut,int y,int scale,int width,int height){}
    private static DensityLayout densityLayout(String dimension,Area area,Line line,HeightRange y,int scale){
        var heights=stockHeights(dimension);scale(scale);
        if(line!=null&&area!=null)throw new IllegalArgumentException("--area can't be used with --slice");
        if(line==null&&y!=null&&y.low()!=y.high())throw new IllegalArgumentException("map density takes a single height");
        Area map=area==null?HERE:area;
        // As native raw density slices do: explicit heights can be outside the
        // world's blocks, but unspecified slices use the full dimension range.
        Cut cut=line==null?null:new Cut(line,y==null?heights:y);
        int inY=y==null?64:y.low();
        long width=cut==null?map.width(scale):cut.width(scale),height=cut==null?map.height(scale):cut.height(scale);
        fits(width,height);
        return new DensityLayout(map,cut,inY,scale,(int)width,(int)height);
    }
    private static DensityDrawn densityPicture(DensityLayout layout,java.util.function.Supplier<StockDensityAssets.Sample> rows,int workers){
        Area map=layout.map;Cut cut=layout.cut;int inY=layout.y,scale=layout.scale,w=layout.width,h=layout.height;
        if(workers<1||workers>4)throw new IllegalArgumentException("invalid density worker count");
        float[] values=new float[w*h];
        // Native density.draw evaluates independent rows first, then scans the
        // finite range and failures in image order. Bands bound pending jobs;
        // each worker writes only its own rows, and SceneBands drains on cancellation.
        SceneBands.run(h,workers,(first,count)->{
            for(int row=first;row<first+count;row++){
                SceneBands.check();var sampler=rows.get();
                for(int col=0;col<w;col++){
                    if((col&255)==0)SceneBands.check();
                    final int x,z,atY;
                    if(cut==null){x=map.x1()+col*scale;z=map.z1()+row*scale;atY=inY;}
                    else {var point=cut.line().at((long)col*scale);x=point.x();z=point.z();atY=(int)((long)cut.heights().low()+(long)(h-1-row)*scale);}
                    values[row*w+col]=sampler.at(x,atY,z);
                }
            }
        });
        float min=Float.POSITIVE_INFINITY,max=Float.NEGATIVE_INFINITY;
        for(float v:values)if(Float.isFinite(v)){min=Math.min(min,v);max=Math.max(max,v);}
        if(min>max)min=max=0;
        float farthest=Math.max(Math.max(max,-min),Float.MIN_NORMAL);
        var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        for(int i=0;i<values.length;i++)pixels[i]=densityColor(values[i],farthest);
        return new DensityDrawn(image,min,max,cut==null?map:null,cut,inY);
    }
}
