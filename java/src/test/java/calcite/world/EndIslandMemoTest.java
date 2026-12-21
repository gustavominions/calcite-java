package calcite.world;

import java.util.Random;

public final class EndIslandMemoTest {
    public static void main(String[] args) {
        var points=new Random(51987L);
        int count=0;
        for(long seed:new long[]{0,1,-1,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var rng=new WorldgenRandom.Legacy(seed);
            rng.consume(17292);
            var noise=TerrainNoise.simplex(rng,true);
            var memo=new EndIslandHeights.Memo(noise);
            compare(noise,memo,0,0);
            compare(noise,memo,Integer.MIN_VALUE,Integer.MAX_VALUE);
            compare(noise,memo,Integer.MAX_VALUE,Integer.MIN_VALUE);
            for(int n=0;n<300;n++) {
                int bound=n%4==0?1800:30000000;
                int x=points.nextInt(-bound,bound),z=points.nextInt(-bound,bound);
                // Reuse, overwrite its slot, then refill the evicted section.
                compare(noise,memo,x,z);
                compare(noise,memo,x,z);
                compare(noise,memo,x>=0?x+64:x-64,z>=0?z+64:z-64);
                compare(noise,memo,x,z);
                compare(noise,memo,-1+n%3,-1+n%3);
                count+=5;
            }
            count+=3;
        }
        System.out.println("end section memo: "+count+" exact float-bit comparisons");
    }

    private static void compare(TerrainNoise noise,EndIslandHeights.Memo memo,int x,int z) {
        if(Float.floatToRawIntBits(EndIslandHeights.sample(noise,x,z))!=Float.floatToRawIntBits(memo.sample(x,z)))
            throw new AssertionError("stale End section at "+x+","+z);
    }
}
