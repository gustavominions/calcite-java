package calcite.world;

/** Diagnostic lane coverage in exactly the six sealed raw terrain
 * fills' admitted early-corner owner; counts are not timings. */
public final class NativeNoiseVectorOwnerTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),STONE=SurfaceAssets.state("minecraft:stone");
    public static void main(String[] args){
        String[] presets={"amplified","overworld"};
        long[] seeds={2955148926496686386L,-7365753926806909212L};
        int[][][] cuts={{{0,0},{-1,-1},{-51,62}},{{0,0},{-1,-1},{-25,48}}};
        long active=0,vector=0,calls=0;
        for(int p=0;p<presets.length;p++){
            var fields=new TerrainDensity(presets[p],seeds[p]);
            for(var cut:cuts[p]){
                int bx=cut[0]<<4,bz=cut[1]<<4,low=-64;
                var aq=new TerrainAquifer(fields,seeds[p],63,AIR,WATER,LAVA,STONE,bx,low,bz,bx+15,319,bz+15);
                var c=fields.context();
                int high=fields.stockSkyTop(c,bx,bz,low,320,aq.skyAbove()),height=high-low;
                var raw=new float[(height+191)/192][];
                for(int i=0;i<raw.length;i++)raw[i]=new float[Math.min(192,height-i*192)*256];
                var rows=new int[height*16];
                if(fields.writeEarlyTiles(c,bx,low,bz,height,raw,rows,aq)==null)
                    throw new AssertionError("ordinary owner refused");
                var count=c.caveVectorCounts();active+=count.active();vector+=count.vector();calls+=count.calls();
                System.out.printf("%s %d %d: %d/%d active octave lanes, %d vector-run calls%n",
                        presets[p],cut[0],cut[1],count.vector(),count.active(),count.calls());
            }
        }
        if(NoiseVolumeVectors.COUNT&&NoiseVolumeVectors.KERNEL!=null&&!Boolean.getBoolean("calcite.referenceNativeCellRectangles")){
            if(active==0||vector==0||vector>active||calls==0)throw new AssertionError("coverage missing");
        }else if(vector!=0||calls!=0)throw new AssertionError("unexpected vectors");
        System.out.printf("same six actual stock cuts: %d/%d active octave lanes vectorized, %d run calls%n",vector,active,calls);
    }
}
