package calcite.world;

import java.util.Map;

/** Exact stock X/Z input memo; class identity and history-sensitive tree decisions remain unchanged. */
public final class StockXzBiomeTargetTest {
    public static void main(String[] args)throws Exception {
        var field=ClimateRouter.class.getDeclaredField("stockXzBiomes");
        field.setAccessible(true);
        var positions=new int[][]{{-5,9},{3,0},{-386,547},{4_200_024,-6_000_017},
                {4_200_040,-6_000_017},{-5,9},{Integer.MIN_VALUE,Integer.MAX_VALUE}};
        long total=0;
        for(String key:new String[]{"minecraft:overworld","minecraft:amplified"})
        for(long seed:new long[]{0,-1,42,67982734,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var climate=new ClimateRouter(key,seed);
            if(field.get(climate)==null)throw new AssertionError("pinned graph did not qualify");
            var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
            var original=source.resolver(climate);
            var fast=source.resolver(climate);
            var a=climate.context();var b=climate.context();
            for(var base:positions)for(int qx=0;qx<4;qx++)for(int qz=0;qz<4;qz++)
                for(int qy=-16;qy<80;qy++) {
                    int x=base[0]+qx,z=base[1]+qz;
                    var want=climate.atQuart(a,x,qy,z);
                    var got=climate.stockBiomeTargetAtQuart(b,x,qy,z);
                    if(!want.equals(got))throw new AssertionError("target differs at "+x+","+qy+","+z);
                    if(!original.find(want).equals(fast.biomeAtQuart(x,qy,z))||!original.history().equals(fast.history()))
                        throw new AssertionError("biome or leaf history differs");
                    total++;
                }
        }
        for(var setting:new String[]{"minecraft:large_biomes","minecraft:nether","minecraft:end"})
            if(field.get(new ClimateRouter(setting,0))!=null)throw new AssertionError("cache leaked to "+setting);
        if(field.get(new ClimateRouter("minecraft:overworld",0,true))!=null
                ||field.get(new ClimateRouter("minecraft:amplified",0,true))!=null
                ||field.get(new ClimateRouter("minecraft:amplified",0,false,true))!=null)
            throw new AssertionError("cache leaked to the terrain graph");
        System.out.println("Stock climate X/Z target memo: "+total+" exact targets, biome decisions and leaf identities");
    }
}
