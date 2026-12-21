package calcite.world;

/** The stock End volume must retain the generic grid kernel's raw float bits. */
public final class EndChunkDensityGridTest {
    public static void main(String[] args) {
        int[][] positions={{0,0},{-16,-16},{1024,0},{-1040,144},{5984,-1936},
                {-30000000,29999984},{29999984,-30000000},{-3792,2592}};
        int[][] vertical={{0,128},{0,16},{16,48},{48,80},{112,16}};
        long compared=0;
        for(long seed:new long[]{0,42,-10016,Long.MIN_VALUE}) {
            var terrain=new TerrainDensity("minecraft:end",seed);
            var generic=terrain.context();
            var exact=terrain.context();
            for(var pos:positions)for(var span:vertical) {
                var box=new TerrainNoise.Volume(16,span[1],16,pos[0],span[0],pos[1],1,1,1);
                var wanted=terrain.densityVolume(generic,box);
                var got=terrain.densityForBaseTerrain(exact,box);
                for(int i=0;i<wanted.length;i++)
                    if(Float.floatToRawIntBits(wanted[i])!=Float.floatToRawIntBits(got[i]))
                        throw new AssertionError("different End grid float: seed="+seed+" box="+box+" offset="+i);
                compared+=wanted.length;
            }
        }
        System.out.println("End dense stock corner grid: "+compared+" exact raw float samples");
    }
}
