package calcite.world;

/** The height-only path must make exactly the old column decision, including void and clipping. */
public final class EndFirstSolidTest {
    public static void main(String[] args) {
        int comparisons=0,solid=0,voids=0;
        var full=new NoiseTerrain.Level(0,256);
        var levels=new NoiseTerrain.Level[]{full,new NoiseTerrain.Level(-64,128),
                new NoiseTerrain.Level(64,64),new NoiseTerrain.Level(112,16),new NoiseTerrain.Level(-64,64),
                new NoiseTerrain.Level(128,16)};
        // Central island, outer islands, central void, cache aliases and the playable-grid limits.
        int[][] origins={{-8,-8},{1024,72},{-1216,1328},{256,480},{10848,-6592},
                {-30_000_000,29_999_976},{29_999_984,-30_000_000},{1024,72}};
        for(long seed:new long[]{0L,42L,-6093050540935248300L,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var terrain=new NoiseTerrain("minecraft:end",seed);
            for(var level:levels) {
                var owner=terrain.endColumns(level);
                for(var xy:origins) {
                    int step=level==full?1:4;
                    for(int dx=0;dx<8;dx+=step) for(int dz=0;dz<8;dz+=step) {
                        int x=xy[0]+dx,z=xy[1]+dz;
                        var expected=terrain.column(x,z,level);
                        int expectedSurface=expected.height()==0?level.minY()-1:expected.worldSurface()-1;
                        int expectedFloor=expected.height()==0?level.minY()-1:expected.oceanFloor()-1;
                        if(owner.first(x,z,false)!=expectedSurface||owner.first(x,z,true)!=expectedFloor)
                            throw new AssertionError("height mismatch: "+seed+" "+level+" "+x+","+z);
                        // Compare before and after warming/reusing corners through the height-only query.
                        var fullColumn=owner.at(x,z);
                        if(fullColumn.worldSurface()!=expected.worldSurface()||fullColumn.oceanFloor()!=expected.oceanFloor())
                            throw new AssertionError("full column fallback changed");
                        comparisons++;
                        if(expected.height()!=0&&expected.worldSurface()>expected.minY())solid++; else voids++;
                    }
                }
            }
            var sampler=new TerrainDensity("minecraft:end",seed).stockEndColumnSampler();
            if(sampler.firstSolid(-30_000_001,0,0,128)!=Integer.MIN_VALUE
                    ||sampler.firstSolid(29_999_985,0,0,128)!=Integer.MIN_VALUE
                    ||sampler.firstSolid(0,0,1,16)!=Integer.MIN_VALUE
                    ||sampler.firstSolid(0,0,0,160)!=Integer.MIN_VALUE)
                throw new AssertionError("changed fast path boundary");
        }
        if(solid==0||voids==0) throw new AssertionError("missing solid or void inputs");
        System.out.println("End first solid: "+comparisons+" exact columns ("+solid+" solid, "+voids+" empty)");
    }
}
