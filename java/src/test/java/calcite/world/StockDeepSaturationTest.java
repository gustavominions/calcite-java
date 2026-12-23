package calcite.world;

import java.util.SplittableRandom;

/** The old noise may be omitted only after the deep cave terrain term saturates. */
public final class StockDeepSaturationTest {
    private static final String[] NOISES={"cave_entrance","spaghetti_roughness_modulator","spaghetti_roughness",
            "spaghetti_3d_rarity","spaghetti_3d_1","spaghetti_3d_2","spaghetti_3d_thickness","cave_layer","cave_cheese",
            "spaghetti_2d_modulator","spaghetti_2d","spaghetti_2d_thickness","spaghetti_2d_elevation",
            "pillar","pillar_rareness","pillar_thickness"};
    public static void main(String[] args) {
        float threshold=Math.nextUp(4.36f),worst=threshold+-2.01f;
        if(!ClimateRouter.stockDeepSaturated(threshold)||ClimateRouter.stockDeepSaturated(4.36f)
                ||ClimateRouter.stockDeepSaturated(Float.NaN)||ClimateRouter.stockDeepSaturated(Float.POSITIVE_INFINITY))
            throw new AssertionError("incorrect saturation admission");
        if(!(worst>2.35f)||Float.floatToRawIntBits(Math.clamp(worst*-.64f+1.5f,0f,.5f))!=0)
            throw new AssertionError("conservative old blend bound did not saturate");
        int compared=0,skipped=0;
        String[] settings={"minecraft:amplified","minecraft:large_biomes","minecraft:overworld"};
        int[][] nodes={{155,157,271},{473,474,484},{542,543,553}};
        for(long seed:new long[]{0,42,-9093333,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var caves=new StockCaveDensity(i->ClimateRouter.stockNoise(NOISES[i-7],seed,false));
            for(int r=0;r<nodes.length;r++) {
                var original=new ClimateRouter(settings[r],seed,true).context();original.blendAccess(null);
                var random=new SplittableRandom(seed);
                var n=nodes[r];
                for(int i=0;i<4096;i++) {
                    int x=i<1225?(i/49/5)*4-16:random.nextInt(-30_000_000,30_000_001);
                    int z=i<1225?(i/49%5)*4-16:random.nextInt(-30_000_000,30_000_001);
                    int y=i<1225?(i%49)*8-64:random.nextInt(-64,321);
                    float prefix=original.asVolume(n[0],x,y,z);
                    float terrain=original.asVolume(n[1],x,y,z);
                    float expected=original.asVolume(n[2],x,y,z);
                    boolean omit=ClimateRouter.stockDeepSaturated(prefix);
                    if(omit){if(!(terrain>2.35f))throw new AssertionError("old blend outside bound");skipped++;}
                    float got=caves.sample(omit?2.5f:terrain,x,y,z);
                    if(Float.floatToRawIntBits(got)!=Float.floatToRawIntBits(expected))
                        throw new AssertionError(settings[r]+" "+seed+" "+x+","+y+","+z+" expected "+expected+" got "+got);
                    compared++;
                }
            }
        }
        if(skipped==0)throw new AssertionError("no saturated deep values");
        System.out.println(compared+" independent raw cave values exact, "+skipped+" saturated deep old-noise omissions");
    }
}
