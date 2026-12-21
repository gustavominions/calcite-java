package calcite.world;

public final class EndMaterialCeilingTest {
    public static void main(String[] args) throws Exception {
        if(args.length==1&&args[0].equals("changed-graph")) {
            var terrain=new NoiseTerrain("minecraft:end",42);
            var chunk=terrain.chunk(0,0,new NoiseTerrain.Level(96,16));
            require(chunk.state(0,104,0)!=0,"changed graph must bypass the material ceiling");
            System.out.println("changed graph: cap disabled");
            return;
        }
        try(var raw=NoiseTerrain.class.getResourceAsStream("terrain-blending-26.4.1.json.gz")) {
            var actual=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(java.util.Objects.requireNonNull(raw).readAllBytes()));
            require(actual.equals("75106bc8b25e0bce102db441f06114e5ca6bf29edc5abc6210e5730f707e19ef"),"asset changed; reverify the ceiling proof");
        }
        var level=new NoiseTerrain.Level(0,256);
        int[][] positions={{0,0},{-131,64},{73,-4},{118,34},{-118,-900},{-1875000,1874999},{1874999,-1875000},{-1875001,0},{1875000,0}};
        int samples=0, nonAir=0;
        var partials=java.util.List.of(new NoiseTerrain.Level(-64,384),new NoiseTerrain.Level(80,32),
                new NoiseTerrain.Level(96,16),new NoiseTerrain.Level(112,16),new NoiseTerrain.Level(128,16),
                new NoiseTerrain.Level(-64,16));
        for(long seed:new long[]{0,-1,42,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var terrain=new NoiseTerrain("minecraft:end",seed);
            for(int[] pos:positions) {
                var sizes=pos[0]==0||pos[0]==73?partials:java.util.List.of(level);
                for(var height:sizes) {
                    var actual=terrain.chunk(pos[0],pos[1],height);
                    // An explicit zero addition bypasses the cap, and cannot
                    // change the original density's >0 material test.
                    var baseline=terrain.chunk(pos[0],pos[1],height,(x,y,z)->0f);
                    require(actual.level().equals(baseline.level()),"level");
                    for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                        require(actual.worldSurface(x,z)==baseline.worldSurface(x,z),"surface");
                        require(actual.oceanFloor(x,z)==baseline.oceanFloor(x,z),"floor");
                        for(int y=height.minY();y<height.topExclusive();y++) {
                            require(actual.state(x,y,z)==baseline.state(x,y,z),"states");
                            if(actual.state(x,y,z)!=0) nonAir++;
                            samples++;
                        }
                    }
                    for(int y=height.minY()>>4;y<height.topExclusive()>>4;y++)
                        require(actual.fluidUpdates(y).equals(baseline.fluidUpdates(y)),"marks");
                }
            }
            var adjusted=terrain.chunk(0,0,level,(x,y,z)->100f);
            require(adjusted.state(0,104,0)!=0,"non-null adjustment bypass");
            var blend=new ClimateRouter.BlendAccess() {
                @Override public float alpha(int x,int z) { return 1f; }
                @Override public float offset(int x,int z) { return 0f; }
                @Override public float density(int x,int y,int z,float p) { return 100f; }
            };
            require(terrain.chunk(0,0,level,null,blend).state(0,104,0)!=0,"non-null blending bypass");
        }
        require(nonAir>0,"solid reference control");
        System.out.println(samples+" material blocks plus all heights and marks exact");
    }

    private static void require(boolean okay,String label) {
        if(!okay) throw new AssertionError(label);
    }
}
