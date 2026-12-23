package calcite.world;

import java.util.SplittableRandom;

/** The shallow lower bound cannot change the original float minimum. */
public final class StockShallowPreboundTest {
    private static final String[] NOISES={"cave_entrance","spaghetti_roughness_modulator","spaghetti_roughness",
            "spaghetti_3d_rarity","spaghetti_3d_1","spaghetti_3d_2","spaghetti_3d_thickness","cave_layer","cave_cheese",
            "spaghetti_2d_modulator","spaghetti_2d","spaghetti_2d_thickness","spaghetti_2d_elevation",
            "pillar","pillar_rareness","pillar_thickness"};
    private static void exact(float a,float b) {
        if(Float.floatToRawIntBits(a)!=Float.floatToRawIntBits(b))throw new AssertionError("bound changed result: "+a+" vs "+b);
    }
    public static void main(String[] args) {
        int actual=0,forced=0;
        String[] settings={"minecraft:amplified","minecraft:large_biomes","minecraft:overworld"};
        int[] values={157,474,543},roots={271,484,553};
        float[] probes={-1_000_000f,-100f,-10f,-1f,-.5f,-.1f,-0f,0f,.1f,.5f,1f,Math.nextDown(1.5625f),1.5625f,2.5f};
        for(long seed:new long[]{0,42,-9093333,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var old=new StockCaveDensity(i->ClimateRouter.stockNoise(NOISES[i-7],seed,false));
            var fast=new StockCaveDensity(i->ClimateRouter.stockNoise(NOISES[i-7],seed,false),true);
            var scratch=fast.scratch();
            for(int r=0;r<roots.length;r++) {
                var original=new ClimateRouter(settings[r],seed,true).context();original.blendAccess(null);
                var random=new SplittableRandom(seed);
                scratch.clear();
                for(int i=0;i<4096;i++) {
                    int x=i<1225?(i/49/5)*4-16:random.nextInt(-30_000_000,30_000_001);
                    int z=i<1225?(i/49%5)*4-16:random.nextInt(-30_000_000,30_000_001);
                    int y=i<1225?(i%49)*8-64:random.nextInt(-64,321);
                    float terrain=original.asVolume(values[r],x,y,z);
                    float expected=original.asVolume(roots[r],x,y,z);
                    exact(expected,fast.sample(terrain,x,y,z,scratch));actual++;
                    if(i%17==0)for(float t:probes){exact(old.sample(t,x,y,z),fast.sample(t,x,y,z,scratch));forced++;}
                }
            }
        }
        System.out.println(actual+" independent raw cave values and "+forced+" forced threshold values exact");
    }
}
