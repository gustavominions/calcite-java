package calcite.world;

import java.util.List;
import java.util.Map;
import java.util.Random;

public final class CarverTargetCacheTest {
    public static void main(String[] args) {
        var router = new ClimateRouter("minecraft:overworld",721L);
        var preset = ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","overworld"));
        var cached = preset.resolver(router);
        var reference = preset.resolver(router);
        var grid = new CarverTerrain.CarverTargets();
        var random = new Random(6262L);
        for (int i=0;i<320;i++) {
            int x=random.nextInt(8)-4,z=random.nextInt(8)-4;
            // Revisit, overwrite the same index and alternate signed/overflowed quart positions.
            int[] xx={x,x,x+32,x,Integer.MIN_VALUE,Integer.MAX_VALUE,random.nextInt()};
            int[] zz={z,z,z-32,z,Integer.MAX_VALUE,Integer.MIN_VALUE,random.nextInt()};
            for (int j=0;j<xx.length;j++) {
                int qx=(xx[j]<<4)>>2,qz=(zz[j]<<4)>>2;
                var actual=grid.get(xx[j],zz[j],cached);
                if (!actual.equals(reference.climateAtQuart(qx,0,qz)) ||
                        !cached.find(actual).equals(reference.biomeAtQuart(qx,0,qz)))
                    throw new AssertionError("climate/leaf mismatch at "+xx[j]+","+zz[j]);
            }
        }

        // Place the climate at (0,0) exactly midway between two written temperature ranges.
        // The bounds are half-open in the original tree (upper distance is v-high+1).
        var sample=cached.climateAtQuart(0,0,0);
        int q=Math.toIntExact(sample.temperature());
        var source=ClimateBiomeSource.read(Map.of("type","multi_noise","biomes",List.of(
                point("plains",-2.0f,encoded(q-16)), point("desert",encoded(q+17),2.0f))));
        var ties=source.resolver(router);
        var tieGrid=new CarverTerrain.CarverTargets();
        for(int i=0;i<6;i++) {
            boolean left=(i&1)==0;
            String expected=left?"minecraft:plains":"minecraft:desert";
            var prime=new ClimateRouter.Target(left?-19999:19999,sample.humidity(),sample.continentalness(),
                    sample.erosion(),sample.depth(),sample.weirdness());
            if (!ties.find(prime).equals(expected) || !ties.find(tieGrid.get(0,0,ties)).equals(expected))
                throw new AssertionError("memoized target lost previous-leaf tie: "+expected);
        }
        System.out.println("2240 cached source coordinates and 6 alternating biome ties exact");
    }

    private static float encoded(int value) {
        float f=(value+(value<0?-0.25f:0.25f))/10000.0f;
        if (ClimateRouter.quantize(f)!=value) throw new AssertionError("bad test point");
        return f;
    }
    private static Map<String,Object> point(String biome,float lo,float hi) {
        var range=List.of(-2.0f,2.0f);
        return Map.of("biome",biome,"parameters",Map.of("temperature",List.of(lo,hi),"humidity",range,
                "continentalness",range,"erosion",range,"depth",range,"weirdness",range,"offset",0.0f));
    }
}
