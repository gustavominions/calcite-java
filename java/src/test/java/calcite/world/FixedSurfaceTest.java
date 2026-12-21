package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/** The own fixed source can skip the zoom. External lookups still own their biome decisions. */
public final class FixedSurfaceTest {
    public static void main(String[] args) throws Exception {
        String path=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(path==null) {
            StandaloneSkip.missing("CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        var assets=SurfaceAssets.open(Path.of(path));
        for(String biome:new String[]{"forest","beach","ice_caves","sulfur_caves","badlands",
                "snowy_plains","frozen_ocean","nether_wastes","end_highlands"}) {
            String setting=switch(biome) {
                case "nether_wastes" -> "nether";
                case "end_highlands" -> "end";
                default -> "overworld";
            };
            var level=setting.equals("overworld")?new NoiseTerrain.Level(-64,384):new NoiseTerrain.Level(0,256);
            var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:"+biome));
            var terrain=new SurfaceTerrain(assets,setting,42,source,null);
            for(int i=-1;i<=1;i++) {
                var actual=terrain.chunk(i,2*i,level);
                int[] calls={0};
                var expected=terrain.chunk(i,2*i,level,level,null,null,(x,y,z)->{
                    calls[0]++;
                    return "minecraft:"+biome;
                });
                if(calls[0]==0)throw new AssertionError("skipped external biome lookup");
                compare(actual,expected);
            }
        }
    }

    static void compare(NoiseTerrain.Chunk a,NoiseTerrain.Chunk b) {
        if(!a.level().equals(b.level())||!Arrays.equals(a.copyStates(),b.copyStates()))
            throw new AssertionError("different surface blocks");
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)
            if(a.worldSurface(x,z)!=b.worldSurface(x,z)||a.oceanFloor(x,z)!=b.oceanFloor(x,z))
                throw new AssertionError("different heights at "+x+","+z);
        for(int y=a.level().minY()>>4;y<a.level().topExclusive()>>4;y++)
            if(!a.fluidUpdates(y).equals(b.fluidUpdates(y)))throw new AssertionError("different marks at "+y);
    }
}
