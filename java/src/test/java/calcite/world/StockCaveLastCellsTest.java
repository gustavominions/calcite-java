package calcite.world;

import java.util.SplittableRandom;

/** Last-cell scratch stores gradients only, not the value or sampling coordinates. */
public final class StockCaveLastCellsTest {
    private static final String[] NOISES={"cave_entrance","spaghetti_roughness_modulator","spaghetti_roughness",
            "spaghetti_3d_rarity","spaghetti_3d_1","spaghetti_3d_2","spaghetti_3d_thickness","cave_layer","cave_cheese",
            "spaghetti_2d_modulator","spaghetti_2d","spaghetti_2d_thickness","spaghetti_2d_elevation",
            "pillar","pillar_rareness","pillar_thickness"};
    public static void main(String[] args) {
        int compared=0;
        String[] settings={"minecraft:amplified","minecraft:large_biomes","minecraft:overworld"};
        int[] values={157,474,543},roots={271,484,553};
        StockCaveDensity.Scratch previous=null;
        for(long seed:new long[]{0,42,-9093333,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var caves=new StockCaveDensity(i->ClimateRouter.stockNoise(NOISES[i-7],seed,false));
            var scratch=caves.scratch();
            if(previous!=null) {
                try {caves.sample(2f,0,0,0,previous);throw new AssertionError("foreign owner scratch accepted");}
                catch(IllegalArgumentException expected) {}
            }
            previous=scratch;
            for(int r=0;r<roots.length;r++) {
                var actual=new ClimateRouter(settings[r],seed,true).context();actual.blendAccess(null);
                var coordinates=new SplittableRandom(seed);
                scratch.clear();
                for(int i=0;i<4096;i++) {
                    // Repeated aligned lattice points, negative coordinates, unrelated shifts and changed biases.
                    int x=i<1225?((i/49)/5)*4-16:coordinates.nextInt(-30_000_000,30_000_001);
                    int z=i<1225?((i/49)%5)*4-16:coordinates.nextInt(-30_000_000,30_000_001);
                    int y=i<1225?(i%49)*8-64:coordinates.nextInt(-64,321);
                    if(i>1225&&i%17==0)scratch.clear();
                    float terrain=actual.asVolume(values[r],x,y,z);
                    float expected=actual.asVolume(roots[r],x,y,z);
                    float got=caves.sample(terrain,x,y,z,scratch);
                    if(Float.floatToRawIntBits(expected)!=Float.floatToRawIntBits(got))
                        throw new AssertionError(settings[r]+" "+seed+" "+x+","+y+","+z+" expected "+expected+" got "+got);
                    compared++;
                }
            }
        }
        System.out.println(compared+" exact cached cave samples, clear/repeated and foreign owner tested");
    }
}
