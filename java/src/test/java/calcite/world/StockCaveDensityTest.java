package calcite.world;

import java.util.SplittableRandom;

/** Compare the direct cave body to the independently traversed stock DAG. */
public final class StockCaveDensityTest {
    private static final String[] NOISES={"cave_entrance","spaghetti_roughness_modulator","spaghetti_roughness",
            "spaghetti_3d_rarity","spaghetti_3d_1","spaghetti_3d_2","spaghetti_3d_thickness","cave_layer","cave_cheese",
            "spaghetti_2d_modulator","spaghetti_2d","spaghetti_2d_thickness","spaghetti_2d_elevation",
            "pillar","pillar_rareness","pillar_thickness"};
    public static void main(String[] args) {
        int compared=0,shallow=0,deep=0;
        String[] settings={"minecraft:amplified","minecraft:large_biomes","minecraft:overworld"};
        int[] values={157,474,543},roots={271,484,553};
        for(long seed:new long[]{0,42,-9093333,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var caves=new StockCaveDensity(i->ClimateRouter.stockNoise(NOISES[i-7],seed,false));
            for(int r=0;r<roots.length;r++) {
                var actual=new ClimateRouter(settings[r],seed,true).context();actual.blendAccess(null);
                var coordinates=new SplittableRandom(seed);
                for(int i=0;i<4096;i++) {
                    int x=i<128?i-64:coordinates.nextInt(-30_000_000,30_000_001);
                    int z=i<128?i-64:coordinates.nextInt(-30_000_000,30_000_001);
                    int y=coordinates.nextInt(-64,321);
                    float terrain=actual.asVolume(values[r],x,y,z);
                    float expected=actual.asVolume(roots[r],x,y,z);
                    float got=caves.sample(terrain,x,y,z);
                    if(Float.floatToRawIntBits(got)!=Float.floatToRawIntBits(expected))
                        throw new AssertionError(settings[r]+" "+seed+" "+x+","+y+","+z+" expected "+expected+" got "+got+" terrain "+terrain);
                    if(DensitySelector.inRange(terrain,-1_000_000f,1.5625f))shallow++;else deep++;
                    compared++;
                }
            }
        }
        if(shallow==0||deep==0)throw new AssertionError("both native cave range arms must be exercised");
        System.out.println(compared+" independent cave samples exact: "+shallow+" shallow, "+deep+" deep");
    }
}
