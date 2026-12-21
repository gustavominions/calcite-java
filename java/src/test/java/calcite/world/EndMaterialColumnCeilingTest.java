package calcite.world;

public final class EndMaterialColumnCeilingTest {
    public static void main(String[] args) {
        if(args.length==1&&args[0].equals("changed-graph")) {
            var terrain=new NoiseTerrain("minecraft:end",42);
            var column=terrain.column(0,0,new NoiseTerrain.Level(96,16));
            if(column.state(104)==0)throw new AssertionError("new graph must not truncate");
            System.out.println("changed graph: column cap disabled");
            return;
        }
        int stone=state("stone"), endStone=state("end_stone"), air=state("air"), checks=0;
        long usedCeiling=0;
        int[][] positions={{0,0},{1,-1},{4295,12558},{-578,-950},{378,664},
                {29_999_984,-30_000_000},{29_999_985,-30_000_001},{Integer.MAX_VALUE,Integer.MIN_VALUE}};
        int[][] levels={{0,256},{-64,384},{48,32},{48,64},{80,32},{96,16},{112,16},{112,32},{128,16},{-64,16}};
        for(long seed:new long[]{0,-1,42,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var terrain=new NoiseTerrain("minecraft:end",seed);
            var density=new TerrainDensity("minecraft:end",seed);
            for(var bounds:levels) {
                var level=new NoiseTerrain.Level(bounds[0],bounds[1]);
                var owner=terrain.endColumns(level);
                int low=Math.max(0,level.minY()),fullHeight=Math.max(0,Math.min(128,level.topExclusive())-low);
                for(var p:positions) {
                    float[] raw=fullHeight==0?new float[0]:density.densityForBaseTerrain(density.context(),
                            new TerrainNoise.Volume(1,fullHeight,1,p[0],low,p[1],1,1,1));
                    var actual=terrain.column(p[0],p[1],level);
                    var oracle=terrain.stoneColumn(p[0],p[1],level);
                    var shared=owner.at(p[0],p[1]);
                    int expected=low;
                    for(int dy=0;dy<fullHeight;dy++) {
                        int y=low+dy;
                        boolean solid=raw[dy]>0f;
                        if(solid)expected=y+1;
                        if(y>=96&&!solid)usedCeiling++;
                        if(actual.state(y)!=(solid?endStone:air)||oracle.state(y)!=(solid?stone:air)
                                ||shared.state(y)!=actual.state(y))throw new AssertionError("column block differs");
                        checks++;
                    }
                    for(var got:java.util.List.of(actual,oracle,shared))
                        if(got.minY()!=low||got.height()!=fullHeight||got.worldSurface()!=expected||got.oceanFloor()!=expected)
                            throw new AssertionError("column shape or heightmap differs");
                }
            }
        }
        if(usedCeiling==0)throw new AssertionError("missing ceiling witness");
        System.out.println(checks+" stock/oracle/owner blocks and heights exactly match uncapped density; "+usedCeiling+" air samples >=96");
    }
    private static int state(String name) {
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(
                new calcite.wire.NbtCodec.StringTag("minecraft:"+name));
    }
}
