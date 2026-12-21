package calcite.world;

import java.lang.reflect.Field;
import java.util.Arrays;

public final class EndRouterPlanTest {
    public static void main(String[] args) throws Exception {
        Field graph=ClimateRouter.class.getDeclaredField("functions"), noise=ClimateRouter.class.getDeclaredField("noises");
        graph.setAccessible(true); noise.setAccessible(true);
        for(long seed:new long[]{0,42,-1,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var climate=new ClimateRouter("minecraft:end",seed);
            var terrain=new ClimateRouter("end",seed,true);
            require(count(graph,climate)==12&&count(noise,climate)==0,"End climate closure");
            require(count(graph,terrain)==26&&count(noise,terrain)==0,"End terrain closure");
            require(climate.stockEndErosion()&&terrain.stockEndErosion(),"End mode");
            var context=terrain.context();
            for(int x:new int[]{0,-513,1025,30049}) {
                int z=-x-1;
                for(int y:new int[]{-64,0,16,88,320}) {
                    var loc=new TerrainNoise.Volume(2,3,2,x,y,z,1,1,1);
                    for(int field=0;field<8;field++) {
                        float point=terrain.terrainValue(context,field,x,y,z,false);
                        float bulk=terrain.terrainBulkValue(context,field,x,y,z,loc);
                        require(!Float.isNaN(point)&&!Float.isNaN(bulk),"unresolved reachable field "+field);
                    }
                    climate.atBlock(climate.context(),x,y,z);
                }
            }
        }
        var overworld=new ClimateRouter("minecraft:overworld",42);
        require(count(graph,overworld)==178&&count(noise,overworld)==12,"non-End compile scope changed");
        System.out.println("stock End: 12 climate / 26 terrain nodes, no unrelated normal noises");
    }

    private static long count(Field field,ClimateRouter router) throws Exception {
        return Arrays.stream((Object[])field.get(router)).filter(java.util.Objects::nonNull).count();
    }

    private static void require(boolean okay,String detail) {
        if(!okay) throw new AssertionError(detail);
    }
}
