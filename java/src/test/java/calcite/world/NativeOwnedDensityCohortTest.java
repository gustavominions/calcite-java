package calcite.world;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Complete fresh cohort, including source-proven no initial farm and exact native unwatched FULL center. */
public final class NativeOwnedDensityCohortTest {
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null)calcite.test.StandaloneSkip.missing("verified stock play assets");
        Path root=Path.of(env),bundle=root.resolve("server-26.4.1.jar");var pos=new ChunkPos(3,1);
        var surface=SurfaceAssets.open(root.resolve("surface.json.gz"));var carver=CarverAssets.open(root.resolve("carvers.json.gz"));
        var templates=StockStructureTemplates.open(bundle);var farm=calcite.runtime.StockSpawnSettings.load(bundle);
        var level=new NoiseTerrain.Level(-64,384);var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var bean=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);long id=Thread.currentThread().threadId();
        long cpu=bean.getCurrentThreadCpuTime(),alloc=bean.getThreadAllocatedBytes(id),wall=System.nanoTime();
        var cohort=args.length==1&&args[0].equals("--original")
                ?FreshStockDecoration.withoutStructures(pos,"minecraft:overworld",0,level,source,surface,carver,root.resolve("features.gz"),templates)
                :FreshStockDecoration.withOwnedDensityScratch(pos,"minecraft:overworld",0,level,source,surface,carver,root.resolve("features.gz"),templates);
        while(cohort.advance()){}
        var columns=cohort.takeManagedGeneratedFull().orElseThrow();
        wall=System.nanoTime()-wall;cpu=bean.getCurrentThreadCpuTime()-cpu;alloc=bean.getThreadAllocatedBytes(id)-alloc;
        if(cohort.generatedTerrainSteps()!=225||cohort.decorationOrder().size()!=94)throw new AssertionError("incomplete stock dependency closure");
        if(columns.size()!=9||!farm.provesNoInitialFarm(0,pos,columns.get(pos).terrain().column()))throw new AssertionError("actual zero farm");
        var digest=MessageDigest.getInstance("SHA-256");
        for(var at:FeatureDependencyPlan.window(pos,1)){
            byte[] body=at.equals(pos)?FreshStockLighting.parkManagedGeneratedFull(columns.get(at),0).bytes()
                    :FreshStockLighting.parkManagedNoiseInitializeLight(columns.get(at),0).bytes();
            if(at.equals(pos))try(var in=Objects.requireNonNull(NativeOwnedDensityCohortTest.class.getResourceAsStream("native-managed-generated-full.nbt"))){
                if(body.length!=47684||!Arrays.equals(body,in.readAllBytes()))throw new AssertionError("native generated full");
            }
            digest.update(body);
        }
        var hash=HexFormat.of().formatHex(digest.digest());
        if(!hash.equals("bd5b62bf9b26307872101f4c0f313422af2d1da8bd3cfd2ed0d61dcbdd006208"))
            throw new AssertionError("changed 9-column baseline: "+hash);
        System.out.printf(Locale.ROOT,"actual fresh cohort: %d columns, 47684 exact native center bytes, sha256 %s, wall_ms %.3f cpu_ms %.3f allocated %d%n",
                columns.size(),hash,wall/1e6,cpu/1e6,alloc);
    }
}
