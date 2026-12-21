package calcite.world;

/** Checks height queries against uncapped density and the fallback for a substituted graph. */
public final class EndFirstSolidCeilingTest {
    public static void main(String[] args) {
        if(args.length==1&&args[0].equals("changed-graph")) {
            var graph=new ClimateRouter("minecraft:end",42,true);
            var sampler=graph.stockEndColumnSampler();
            if(graph.provenEndMaterialCeiling()||sampler==null) throw new AssertionError("test needs a different corner DAG");
            int expected=highest(sampler.density(0,0,96,16),96);
            if(expected<104||sampler.firstSolid(0,0,96,16)!=expected
                    ||sampler.firstSolidAtLeast(0,0,96,16,104)!=expected)
                throw new AssertionError("height cutoff reached a different graph");
            System.out.println("changed graph: exact height above the ceiling");
            return;
        }
        int comparisons=0, solids=0, empty=0;
        int[][] bands={{0,128},{0,96},{16,96},{32,64},{64,48},{80,16},{80,32},{96,16},{96,32},{112,16}};
        int[][] origins={{-8,-8},{256,480},{1024,72},{-1216,1328},{10848,-6592},
                {-30_000_000,29_999_976},{29_999_976,-30_000_000},{29_999_984,29_999_984}};
        for(long seed:new long[]{0L,42L,-6093050540935248300L,Long.MIN_VALUE,Long.MAX_VALUE}) {
            var graph=new ClimateRouter("minecraft:end",seed,true);
            if(!graph.provenEndMaterialCeiling()) throw new AssertionError("missing proven graph");
            var sampler=graph.stockEndColumnSampler();
            for(var range:bands) for(var xy:origins) for(int dx:new int[]{0,1,4,7}) for(int dz:new int[]{0,1,4,7}) {
                int x=xy[0]+dx,z=xy[1]+dz,low=range[0],n=range[1];
                var density=sampler.density(x,z,low,n);
                int answer=sampler.firstSolid(x,z,low,n);
                if(density==null) {
                    if(answer!=Integer.MIN_VALUE||sampler.firstSolidAtLeast(x,z,low,n,128)!=Integer.MIN_VALUE)
                        throw new AssertionError("unsupported coordinates entered height acceleration");
                    continue;
                }
                int exact=highest(density,low);
                if(answer!=exact) throw new AssertionError("first height mismatch at "+x+","+z+" range "+low+"/"+n);
                for(int cutoff:new int[]{59,60,61,91,92,95,96,97,112,128}) {
                    int bounded=sampler.firstSolidAtLeast(x,z,low,n,cutoff);
                    if(exact>=Math.max(low,cutoff) ? bounded!=exact : bounded>=Math.max(low,cutoff))
                        throw new AssertionError("bounded height mismatch at "+x+","+z+" with cutoff "+cutoff);
                    comparisons++;
                }
                if(exact>=low)solids++; else empty++;
            }
        }
        if(solids==0||empty==0) throw new AssertionError("incomplete fixture");
        System.out.println("End height ceiling: "+solids+" solid, "+empty+" empty columns, "+comparisons+" matching cutoff decisions");
    }

    private static int highest(float[] density,int low) {
        for(int i=density.length-1;i>=0;i--) if(density[i]>0) return low+i;
        return low-1;
    }
}
