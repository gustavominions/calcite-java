package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** The existing lazy aligned comparison and its isolated demand stage
 * keep exactly the same first touches, edge reads, and native FULL. */
public final class NativeStockBiomeBlockCohortTest {
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null)StandaloneSkip.missing("verified stock play assets");
        Path root=Path.of(env),bundle=root.resolve("server-26.4.1.jar");var pos=new ChunkPos(3,1);
        var surface=SurfaceAssets.open(root.resolve("surface.json.gz"));var carver=CarverAssets.open(root.resolve("carvers.json.gz"));
        var templates=StockStructureTemplates.open(bundle);var farm=calcite.runtime.StockSpawnSettings.load(bundle);
        var level=new NoiseTerrain.Level(-64,384);var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var old=FreshStockDecoration.withStockBiomeBlocks(pos,"minecraft:overworld",0,level,source,surface,carver,root.resolve("features.gz"),templates);
        while(old.advance()){}
        var baseline=take(old,pos,farm);

        var cohort=FreshStockDecoration.withStagedStockBiomeBlocks(pos,"minecraft:overworld",0,level,source,surface,carver,root.resolve("features.gz"),templates);
        int steps=0;
        while(cohort.hasPendingStage()){
            var decoration=cohort.nextDecoration();
            int blocks=cohort.stagedBiomeBlocks(),edges=cohort.stagedBiomeScalars();
            if(!cohort.advance())throw new AssertionError("missing pending stage");
            steps++;
            if(cohort.stagedBiomeBlocks()!=blocks||cohort.stagedBiomeScalars()!=edges){
                if(decoration!=null||cohort.stagedBiomeBlocks()+cohort.stagedBiomeScalars()!=blocks+edges+1)
                    throw new AssertionError("biome job took a mutable decoration claim");
                if(cohort.stagedBiomeBlocks()!=blocks){
                    var history=cohort.stockBiomeHistory();
                    var last=history.getLast();
                    var block=Objects.requireNonNull(last.block());
                    for(int dz=0;dz<4;dz++)for(int dx=0;dx<4;dx++)
                        if(cohort.quart(new ChunkPos((block.x()<<2)+dx,(block.z()<<2)+dz)).size()!=24)
                            throw new AssertionError("incomplete block handoff");
                    if(!history.equals(cohort.stockBiomeHistory()))
                        throw new AssertionError("one block receipt had to be recomputed");
                }
            }
        }
        if(cohort.advance())throw new AssertionError("terminal probe performed a job");
        if(steps!=225+94+cohort.stagedBiomeBlocks()+cohort.stagedBiomeScalars())
            throw new AssertionError("unaccounted for work "+steps);
        var staged=take(cohort,pos,farm);
        if(!old.stockBiomeHistory().equals(cohort.stockBiomeHistory()))
            throw new AssertionError("changed scalar edge/block first-touch history");
        if(cohort.stagedBiomeBlocks()!=9||cohort.stockBiomeHistory().size()!=cohort.stagedBiomeBlocks()+cohort.stagedBiomeScalars())
            throw new AssertionError("a demand still ran inside decoration in this cut "+cohort.stagedBiomeBlocks());
        Path physical=Files.createTempDirectory("native-biome-stage-");
        try{
            for(var entry:staged.entrySet()){
                var at=entry.getKey();byte[] body=entry.getValue();
                if(!Arrays.equals(baseline.get(at),body))throw new AssertionError("changed comparison owner "+at);
                try(var region=AnvilRegionFile.open(physical,at.regionX(),at.regionZ(),true)){
                    region.write(at,body,AnvilCompression.DEFLATE,42);
                }
                try(var region=AnvilRegionFile.openReadOnly(physical,at.regionX(),at.regionZ())){
                    if(!Arrays.equals(body,region.read(at).orElseThrow()))throw new AssertionError("cold handoff changed "+at);
                }
            }
        }finally{try(var all=Files.walk(physical)){for(var f:all.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}

        var abandoned=FreshStockDecoration.withStagedStockBiomeBlocks(pos,"minecraft:overworld",0,level,source,surface,carver,root.resolve("features.gz"),templates);
        withdrawAfterBlock(abandoned);
        System.out.printf(Locale.ROOT,"staged %d aligned stock biome jobs / %d scalar edge stages, %d exact ordered first-touch misses, %d bounded CPU turns, nine physical cold outputs; withdrawn worker never handed over a cohort%n",
                cohort.stagedBiomeBlocks(),cohort.stagedBiomeScalars(),cohort.stockBiomeHistory().size(),steps);
    }
    private static Map<ChunkPos,byte[]> take(FreshStockDecoration cohort,ChunkPos pos,calcite.runtime.StockSpawnSettings farm)throws Exception{
        var columns=cohort.takeManagedGeneratedFull().orElseThrow();
        if(cohort.generatedTerrainSteps()!=225||cohort.decorationOrder().size()!=94||columns.size()!=9||
                !farm.provesNoInitialFarm(0,pos,columns.get(pos).terrain().column()))throw new AssertionError("incomplete actual cohort");
        if(cohort.stockBiomeBlockSteps()!=9)throw new AssertionError("missing native aligned job use: "+cohort.stockBiomeBlockSteps());
        var digest=MessageDigest.getInstance("SHA-256");var result=new LinkedHashMap<ChunkPos,byte[]>();
        for(var at:FeatureDependencyPlan.window(pos,1)){
            byte[] body=at.equals(pos)?FreshStockLighting.parkManagedGeneratedFull(columns.get(at),0).bytes()
                    :FreshStockLighting.parkManagedNoiseInitializeLight(columns.get(at),0).bytes();
            if(at.equals(pos))try(var in=Objects.requireNonNull(NativeStockBiomeBlockCohortTest.class.getResourceAsStream("native-managed-generated-full.nbt"))){
                if(body.length!=47684||!Arrays.equals(body,in.readAllBytes()))throw new AssertionError("native generated full");
            }
            result.put(at,body);digest.update(body);
        }
        var hash=HexFormat.of().formatHex(digest.digest());
        if(!hash.equals("bd5b62bf9b26307872101f4c0f313422af2d1da8bd3cfd2ed0d61dcbdd006208"))
            throw new AssertionError("changed native/ordinary nine-column body: "+hash);
        return Map.copyOf(result);
    }

    /** Use the real decoration worker/permit, not a new cancellation
     * protocol or a public generation admission. The wrapper only releases
     * the test's permit immediately after the first complete native job. */
    private static void withdrawAfterBlock(FreshStockDecoration body)throws Exception{
        var permit=new AtomicBoolean(true);
        var cut=new StockWorldGeneration.Cohort(){
            public ChunkPos nextDecoration(){return body.nextDecoration();}
            public boolean advance(){
                boolean more=body.advance();
                if(body.stagedBiomeBlocks()!=0)permit.set(false);
                return more;
            }
            public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){
                throw new AssertionError("withdrawn owner tried to hand over");
            }
        };
        Class<?> jobs=Class.forName("calcite.runtime.LiveDecorationJobs");
        var ctor=jobs.getDeclaredConstructor(Executor.class);ctor.setAccessible(true);
        var worker=ctor.newInstance((Executor)Runnable::run);
        var method=jobs.getDeclaredMethod("advance",StockWorldGeneration.Cohort.class,AtomicBoolean.class);method.setAccessible(true);
        var result=(CompletableFuture<?>)method.invoke(worker,cut,permit);
        if(result.get(1,TimeUnit.SECONDS)!=null||permit.get()||body.stagedBiomeBlocks()!=1||body.stockBiomeBlockSteps()!=1
                ||body.take().isPresent()||!body.hasPendingStage())
            throw new AssertionError("withdrawn worker resumed or took an incomplete cohort");
    }
}
