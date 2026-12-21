package calcite.world;

/** Validate every float of admitted dense volumes against the untouched general interpreter. */
public final class OverworldDenseGridTest {
    public static void main(String[] args) {
        check("minecraft:overworld");
        check("minecraft:amplified");
    }

    private static void check(String settings) {
        int[][] positions={{0,0},{-16,-16},{-32,112},{320,-64},{1040,1976},{5984,-1936},
            {-30000000,29999984},{29999984,-30000000},{-33792,24352}};
        int[][] height={{-64,192},{128,192},{-64,24},{-40,16},{16,64},{312,8}};
        long compared=0;
        for(long seed:new long[]{0,42,-9093333,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var terrain=new TerrainDensity(settings,seed);
            var route=new ClimateRouter(settings,seed,true);
            var generic=terrain.context();var patched=route.context();
            for(var xz:positions)for(var y:height) {
                var v=new TerrainNoise.Volume(16,y[1],16,xz[0],y[0],xz[1],1,1,1);
                var actual=route.stockOverworldChunkDensity(patched,v);
                if(!OverworldDenseGrid.eligible(v)) {
                    if(actual!=null)throw new AssertionError("ineligible volume");
                    continue;
                }
                if(actual==null)throw new AssertionError("stock volume did not enter kernel");
                var expected=terrain.densityVolume(generic,v);
                for(int i=0;i<expected.length;i++)if(Float.floatToRawIntBits(actual[i])!=Float.floatToRawIntBits(expected[i]))
                    throw new AssertionError("different float: "+seed+" "+v+" offset "+i+" expected "+expected[i]+" got "+actual[i]);
                compared+=actual.length;
            }

            var test=new TerrainNoise.Volume(16,16,16,0,0,0,1,1,1);
            patched.blendAccess(new ClimateRouter.BlendAccess() {
                public float alpha(int a,int b){return .25f;}
                public float offset(int a,int b){return .25f;}
                public float density(int a,int b,int c,float d){return d*.5f;}
            });
            if(route.stockOverworldChunkDensity(patched,test)!=null)throw new AssertionError("accepted blended context");
            var columns=new NoiseTerrain(settings,seed);
            var bounds=new NoiseTerrain.Level(-64,384);
            var with=columns.chunk(0,0,bounds);
            var without=columns.chunk(0,0,bounds,(x,y,z)->0f);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
                if(with.worldSurface(x,z)!=without.worldSurface(x,z)||with.oceanFloor(x,z)!=without.oceanFloor(x,z))
                    throw new AssertionError("different stock surface");
                for(int y=bounds.minY();y<bounds.topExclusive();y++)
                    if(with.state(x,y,z)!=without.state(x,y,z))throw new AssertionError("different stock material");
            }
            for(int sy=bounds.minY()>>4;sy<bounds.topExclusive()>>4;sy++)
                if(!with.fluidUpdates(sy).equals(without.fluidUpdates(sy)))throw new AssertionError("different fluid marks");
        }
        System.out.println(settings+" dense grid: "+compared+" raw floats exact, plus blocks, heightmaps and fluid marks");
    }
}
