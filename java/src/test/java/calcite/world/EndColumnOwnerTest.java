package calcite.world;

/** Long-lived End structure sampler must preserve all bits on hits, misses and evictions. */
public final class EndColumnOwnerTest {
    public static void main(String[] args) {
        long checked=0;
        int[][] origins={{0,0},{1024,72},{-1216,1328},{10848,-6592},{-30_000_000,29_999_968},{1024,72}};
        for(long seed:new long[]{0L,42L,Long.MIN_VALUE}) {
            var graph=new TerrainDensity("minecraft:end",seed);
            var expected=graph.context();
            var memo=graph.stockEndColumnSampler();
            for(var origin:origins)for(int dy:new int[]{0,64,112})for(int x=0;x<8;x++)for(int z=0;z<8;z++) {
                int height=128-dy;
                var wanted=graph.densityVolume(expected,new TerrainNoise.Volume(1,height,1,
                        origin[0]+x,dy,origin[1]+z,1,1,1));
                var actual=memo.density(origin[0]+x,origin[1]+z,dy,height);
                for(int i=0;i<wanted.length;i++)
                    if(Float.floatToRawIntBits(wanted[i])!=Float.floatToRawIntBits(actual[i]))
                        throw new AssertionError("different reusable End density sample at "+origin[0]+","+origin[1]+":"+i);
                checked+=wanted.length;
            }
            var terrain=new NoiseTerrain("minecraft:end",seed);
            var level=new NoiseTerrain.Level(0,256);
            var owner=terrain.endColumns(level);
            for(var origin:origins)for(int x=0;x<8;x++)for(int z=0;z<8;z++) {
                var a=terrain.column(origin[0]+x,origin[1]+z,level);
                var b=owner.at(origin[0]+x,origin[1]+z);
                if(a.minY()!=b.minY()||a.height()!=b.height()||a.worldSurface()!=b.worldSurface()||a.oceanFloor()!=b.oceanFloor())
                    throw new AssertionError("different End column height");
                for(int y=0;y<a.height();y++)if(a.state(y)!=b.state(y))throw new AssertionError("different End column block");
            }
        }
        if(new NoiseTerrain("minecraft:overworld",42).endColumns(new NoiseTerrain.Level(0,64))!=null)
            throw new AssertionError("enabled End column cache for another dimension");
        System.out.println("End owner memo: "+checked+" exact raw density samples and 1152 exact block columns");
    }
}
