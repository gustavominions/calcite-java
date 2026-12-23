package calcite.world;

import java.util.SplittableRandom;

/** Fixed noodle corners against their untouched graph in both Y range branches. */
public final class StockNoodleDensityTest {
    public static void main(String[] args) {
        int compared=0,inside=0,outside=0;
        int[] roots={281,289,292,296};
        String[] names={"noodle","noodle_thickness","noodle_ridge_a","noodle_ridge_b"};
        int[] yEnds={-4065,-4064,-61,-60,-59,319,320,321,322,4062,4063};
        for(long seed:new long[]{0,42,-9093333,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var route=new ClimateRouter("minecraft:overworld",seed,true);
            var old=route.context();old.blendAccess(null);
            var random=new SplittableRandom(seed);
            for(int kind=0;kind<roots.length;kind++) {
                var noise=ClimateRouter.stockNoise(names[kind],seed,false);
                for(int i=0;i<4096;i++) {
                    int x=random.nextInt(-30_000_000,30_000_001),z=random.nextInt(-30_000_000,30_000_001);
                    int y=i%3==0?yEnds[(i/3)%yEnds.length]:random.nextInt(-64,328);
                    float expected=old.asVolume(roots[kind],x,y,z);
                    float got=ClimateRouter.stockNoodle(noise,kind,x,y,z);
                    if(Float.floatToRawIntBits(expected)!=Float.floatToRawIntBits(got))
                        throw new AssertionError(names[kind]+" "+seed+" "+x+","+y+","+z+" expected "+expected+" got "+got);
                    if(y>= -60&&y<321)inside++;else outside++;
                    compared++;
                }
            }
        }
        if(inside==0||outside==0)throw new AssertionError("both Y arms required");
        System.out.println(compared+" independent noodle corners exact: "+inside+" active; "+outside+" range fallback");
    }
}
