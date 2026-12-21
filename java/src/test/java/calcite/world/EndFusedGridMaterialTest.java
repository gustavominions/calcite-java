package calcite.world;

/** Fusing stock End interpolation and materialization must not change blocks, heights or marks. */
public final class EndFusedGridMaterialTest {
    public static void main(String[] args) {
        for(int raw=0;raw<0x800000;raw++) {
            checkThreshold(Float.intBitsToFloat(raw));
            checkThreshold(Float.intBitsToFloat(raw|0x80000000));
        }
        var rng=new java.util.Random(9981L);
        for(int i=0;i<100_000;i++)checkThreshold(Float.intBitsToFloat(rng.nextInt()));
        for(float edge:new float[]{Float.NEGATIVE_INFINITY,Float.POSITIVE_INFINITY,Float.NaN,1f,-1f})checkThreshold(edge);

        long observed=0;
        int[][] chunks={{0,0},{71,-4},{-69,-23},{-1,2},{900,-2403},{1_874_999,-1_875_000}};
        var levels=new NoiseTerrain.Level[]{new NoiseTerrain.Level(0,256),new NoiseTerrain.Level(-32,112),
                new NoiseTerrain.Level(32,48),new NoiseTerrain.Level(112,32),new NoiseTerrain.Level(128,128)};
        for(long seed:new long[]{0,42,Long.MIN_VALUE}) {
            var terrain=new NoiseTerrain("minecraft:end",seed);
            for(var pos:chunks)for(var level:levels) {
                var got=terrain.chunk(pos[0],pos[1],level);
                var want=terrain.chunk(pos[0],pos[1],level,(x,y,z)->0f);
                var stone=terrain.stoneChunk(pos[0],pos[1],level,null);
                var refStone=terrain.stoneChunk(pos[0],pos[1],level,(x,y,z)->0f);
                check(got,want);check(stone,refStone);
                observed+=(long)level.height()*256*2;
            }
        }
        System.out.println("End fused grid: "+observed+" equal blocks, plus exact heightmaps and fluid marks");
    }

    private static void checkThreshold(float raw) {
        if(NoiseTerrain.endSolid(raw)!=((DensityUnary.SQUEEZE.sample(raw)+0f)>0f))
            throw new AssertionError("different positive density at raw bits "+Float.floatToRawIntBits(raw));
    }

    private static void check(NoiseTerrain.Chunk actual,NoiseTerrain.Chunk expected) {
        var level=actual.level();
        for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
            if(actual.worldSurface(x,z)!=expected.worldSurface(x,z)||actual.oceanFloor(x,z)!=expected.oceanFloor(x,z))
                throw new AssertionError("materialized height differs");
            for(int y=level.minY();y<level.topExclusive();y++)if(actual.state(x,y,z)!=expected.state(x,y,z))
                throw new AssertionError("materialized block differs");
        }
        for(int s=level.minY()>>4;s<level.topExclusive()>>4;s++)
            if(!actual.fluidUpdates(s).equals(expected.fluidUpdates(s)))throw new AssertionError("different fluid marks");
    }
}
