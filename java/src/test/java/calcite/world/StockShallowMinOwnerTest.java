package calcite.world;

/** Count omitted lanes in the actual raw benchmark's six admitted early
 * material cuts, without timing or substituting a different density source. */
public final class StockShallowMinOwnerTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),STONE=SurfaceAssets.state("minecraft:stone");
    public static void main(String[] args){
        if(!StockCaveDensity.shallowMinEnabled())throw new AssertionError("explicit candidate required");
        String[] presets={"amplified","overworld","large_biomes"};
        long[] seeds={2955148926496686386L,-7365753926806909212L,42L};
        int[][][] cuts={{{0,0},{-1,-1},{-51,62}},{{0,0},{-1,-1},{-25,48}},{{-3,5},{75,-75},{1256,1257}}};
        int benchmarkActive=0,benchmarkShallow=0,benchmarkOmitted=0;
        for(int p=0;p<presets.length;p++){
            var fields=new TerrainDensity(presets[p],seeds[p]);
            for(var cut:cuts[p]){
                int bx=cut[0]<<4,bz=cut[1]<<4,low=-64;
                var aq=new TerrainAquifer(fields,seeds[p],63,AIR,WATER,LAVA,STONE,bx,low,bz,bx+15,319,bz+15,null);
                var c=fields.context();
                int high=fields.stockSkyTop(c,bx,bz,low,320,aq.skyAbove()),height=high-low;
                var raw=new float[(height+191)/192][];
                for(int i=0;i<raw.length;i++)raw[i]=new float[Math.min(192,height-i*192)*256];
                var rows=new int[height*16];
                if(fields.writeEarlyTiles(c,bx,low,bz,height,raw,rows,aq)==null)
                    throw new AssertionError("actual stock early cut declined");
                var count=c.caveShallowCounts();
                if(count.active()==0||count.shallow()>count.active()||count.omitted()>count.shallow())
                    throw new AssertionError("strict bound owner not selected");
                System.out.printf("%s %d %d: active=%d shallow=%d omitted=%d%n",
                        presets[p],cut[0],cut[1],count.active(),count.shallow(),count.omitted());
                if(p<2){benchmarkActive+=count.active();benchmarkShallow+=count.shallow();benchmarkOmitted+=count.omitted();}
            }
        }
        if(benchmarkOmitted==0)throw new AssertionError("raw benchmark emitted no actual omitted lanes");
        System.out.printf("same six benchmark fills: %d/%d active lanes omitted (%d shallow), %d total 3D rarity/spaghetti stack samples avoided%n",
                benchmarkOmitted,benchmarkActive,benchmarkShallow,benchmarkOmitted*3);
    }
}
