package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Same ordinary actual fresh owner; only the explicitly selected biome job changes. */
public final class NativeStockBiomeBlockCohortTest {
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null)StandaloneSkip.missing("verified stock play assets");
        Path root=Path.of(env),bundle=root.resolve("server-26.4.1.jar");var pos=new ChunkPos(3,1);
        var surface=SurfaceAssets.open(root.resolve("surface.json.gz"));var carver=CarverAssets.open(root.resolve("carvers.json.gz"));
        var templates=StockStructureTemplates.open(bundle);var farm=calcite.runtime.StockSpawnSettings.load(bundle);
        var level=new NoiseTerrain.Level(-64,384);var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var cohort=FreshStockDecoration.withStockBiomeBlocks(pos,"minecraft:overworld",0,level,source,surface,carver,root.resolve("features.gz"),templates);
        while(cohort.advance()){}
        var columns=cohort.takeManagedGeneratedFull().orElseThrow();
        if(cohort.generatedTerrainSteps()!=225||cohort.decorationOrder().size()!=94||columns.size()!=9||
                !farm.provesNoInitialFarm(0,pos,columns.get(pos).terrain().column()))throw new AssertionError("incomplete actual cohort");
        if(cohort.stockBiomeBlockSteps()!=9)throw new AssertionError("missing native aligned job use: "+cohort.stockBiomeBlockSteps());
        var digest=MessageDigest.getInstance("SHA-256");
        for(var at:FeatureDependencyPlan.window(pos,1)){
            byte[] body=at.equals(pos)?FreshStockLighting.parkManagedGeneratedFull(columns.get(at),0).bytes()
                    :FreshStockLighting.parkManagedNoiseInitializeLight(columns.get(at),0).bytes();
            if(at.equals(pos))try(var in=Objects.requireNonNull(NativeStockBiomeBlockCohortTest.class.getResourceAsStream("native-managed-generated-full.nbt"))){
                if(body.length!=47684||!Arrays.equals(body,in.readAllBytes()))throw new AssertionError("native generated full");
            }
            digest.update(body);
        }
        var hash=HexFormat.of().formatHex(digest.digest());
        if(!hash.equals("bd5b62bf9b26307872101f4c0f313422af2d1da8bd3cfd2ed0d61dcbdd006208"))
            throw new AssertionError("changed native/ordinary nine-column body: "+hash);
        System.out.printf(Locale.ROOT,"actual %d aligned stock biome jobs, %d terrain jobs, %d decoration passes, %d output columns; 47684 exact native center bytes, SHA256 %s%n",
                cohort.stockBiomeBlockSteps(),cohort.generatedTerrainSteps(),cohort.decorationOrder().size(),columns.size(),hash);
    }
}
