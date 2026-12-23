package calcite.world;
import java.util.*;
public final class ClimateColumnCacheTest {
    public static void main(String[] args){
        long cases=0;
        for(String setting:List.of("overworld","large_biomes","amplified","nether","caves","floating_islands","end")){
            String preset=setting.equals("nether")?"minecraft:nether":"minecraft:overworld";
            var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset",preset));
            for(long seed:new long[]{0,-1,7691288805808601729L})for(boolean legacy:new boolean[]{false,true}){
                var graph=new ClimateRouter(setting,seed,false,legacy);
                var fast=source.resolver(graph);var slow=source.resolver(graph);
                for(int z=-4;z<4;z++)for(int x=-4;x<4;x++)for(int y=-16;y<80;y+=3){
                    var cached=fast.cachedClimateAtQuart(x,y,z);var direct=slow.climateAtQuart(x,y,z);
                    if(!cached.equals(direct))throw new AssertionError(setting+" climate target "+cached+" != "+direct);
                    if(!fast.biomeAtQuart(x,y,z).equals(slow.find(direct)))throw new AssertionError(setting+" biome order");
                    cases++;
                }
                for(int x:new int[]{Integer.MIN_VALUE,Integer.MAX_VALUE,-536870912,536870911,2048,-2048,0})
                    for(int z:new int[]{Integer.MIN_VALUE,Integer.MAX_VALUE,0,2048,-2048})for(int y:new int[]{-16,20,75}){
                        var direct=slow.climateAtQuart(x,y,z);
                        if(!fast.cachedClimateAtQuart(x,y,z).equals(direct))throw new AssertionError("boundary target");
                        if(!fast.biomeAtQuart(x,y,z).equals(slow.find(direct)))throw new AssertionError("boundary biome");
                        cases++;
                    }
            }
        }
        System.out.println(cases+" exact climate and biome comparisons");
    }
}
