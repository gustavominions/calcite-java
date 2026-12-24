package calcite.world;

import java.util.Map;
import java.util.Random;

/** Compare history-sensitive stock biome lookups with the original tree search. */
public final class BiomeDepthGroupTest {
    public static void main(String[] args) {
        var random=new Random(0x71e5L);
        int count=0;
        for(String setting:new String[]{"minecraft:overworld","minecraft:amplified","minecraft:large_biomes"})
            for(long seed:new long[]{0,42,-1,Long.MIN_VALUE}) {
                var climate=new ClimateRouter(setting,seed);
                var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
                var scalar=source.resolver(climate);
                var bulk=source.resolver(climate);
                var context=climate.context();
                for(int i=0;i<512;i++) {
                    int x=i<32?i-16:random.nextInt(15_000_001)-7_500_000;
                    int z=i<32?16-i:random.nextInt(15_000_001)-7_500_000;
                    int y=random.nextInt(120)-32;
                    if((i&31)==0) {
                        var history=scalar.history();
                        bulk.restoreHistory(history);
                    }
                    String expected=scalar.find(climate.atQuart(context,x,y,z));
                    String actual=bulk.biomeAtQuart(x,y,z);
                    if(!expected.equals(actual)||!scalar.history().equals(bulk.history()))
                        throw new AssertionError(setting+" "+seed+" "+x+" "+y+" "+z);
                    count++;
                }
            }
        System.out.println(count+" exact biome decisions and leaf histories");
    }
}
