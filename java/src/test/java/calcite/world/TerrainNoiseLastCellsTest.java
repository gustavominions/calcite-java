package calcite.world;

import java.util.*;

/** Exact scalar volume-point result, one last-cell scratch per immutable lattice and owner. */
public final class TerrainNoiseLastCellsTest {
    private static final List<TerrainNoise.NormalParameters> PARAMETERS=List.of(
            new TerrainNoise.NormalParameters(1,-9,6,TerrainNoise.Normalization.ENABLED,
                    List.of(1.5,0.0,1.0,0.0,0.0,0.0)),
            new TerrainNoise.NormalParameters(.75,-5,4,TerrainNoise.Normalization.LEGACY,List.of()),
            new TerrainNoise.NormalParameters(.125,2,4,TerrainNoise.Normalization.DISABLED,List.of(1.0,2.0,.5,0.0)),
            new TerrainNoise.NormalParameters(1,-1,3,TerrainNoise.Normalization.ENABLED,List.of(0.0,0.0,0.0)));
    private static final double[][] SCALES={{.75,.5},{1,1},{2,1},{1.3333333333333333,1.3333333333333333},
            {.6666666666666666,.6666666666666666},{.5,.5},{1,8},{1,0},{25,.3},
            {1.0/1024,1.0/2048},{1e6,1e6},{-0.0,.25},{-1,-0.0}};
    private static final int[][] ORIGINS={{0,-64,0},{-117,-64,245},{-30_000_000,128,29_999_984}};
    private static long checked,positiveZero,negativeZero;
    private static void equals(float expected,float got){
        int a=Float.floatToRawIntBits(expected),b=Float.floatToRawIntBits(got);
        if(a!=b)throw new AssertionError("scalar 0x"+Integer.toHexString(a)+" differs from last cell 0x"+Integer.toHexString(b));
        checked++;
        if(a==0)positiveZero++;
        if(a==0x8000_0000)negativeZero++;
    }
    private static void compare(TerrainNoise n,TerrainNoise.LastCells wrong,long seed){
        var owner=n.newLastCells();var peer=n.newLastCells();
        var rng=new SplittableRandom(seed);
        for(int[] base:ORIGINS)for(double[] scale:SCALES){
            owner.clear();peer.clear();int i=0;
            for(int ix=0;ix<5;ix++)for(int iz=0;iz<5;iz++)for(int iy=0;iy<25;iy++){
                int x=base[0]+ix*4,y=base[1]+iy*8,z=base[2]+iz*4;
                float amplitude=switch(i%7){case 0->-0.0f;case 1->0f;case 2->-.375f;default->1f;};
                float expected=n.volumePoint(x,y,z,scale[0],scale[1],amplitude);
                // Real X/Z/Y point order; occasional owner reset, repeated sample, or unrelated owner.
                if(i%99==0)owner.clear();
                equals(expected,n.volumePointLastCells(x,y,z,scale[0],scale[1],amplitude,owner));
                if(i%11==0){
                    equals(expected,n.volumePointLastCells(x,y,z,scale[0],scale[1],amplitude,owner));
                    equals(expected,n.volumePointLastCells(x,y,z,scale[0],scale[1],amplitude,peer));
                }
                if(i%53==0)equals(expected,n.volumePointLastCells(x,y,z,scale[0],scale[1],amplitude,wrong));
                i++;
            }
            // Interleave owners through arbitrary out-of-order valid coordinates.
            for(int k=0;k<32;k++){
                int x=base[0]+rng.nextInt(16),y=base[1]+rng.nextInt(200),z=base[2]+rng.nextInt(16);
                float expected=n.volumePoint(x,y,z,scale[0],scale[1],1);
                equals(expected,n.volumePointLastCells(x,y,z,scale[0],scale[1],1,k%2==0?owner:peer));
            }
        }
    }
    public static void main(String[] args){
        var wrong=TerrainNoise.perlin(TerrainNoise.RandomKind.XOROSHIRO,9981).newLastCells();
        for(var kind:TerrainNoise.RandomKind.values())
            for(long seed:new long[]{0,-1,Long.MIN_VALUE,Long.MAX_VALUE}){
                for(var p:PARAMETERS)compare(TerrainNoise.normal(kind,seed,p,false),wrong,seed);
                compare(TerrainNoise.perlin(kind,seed),wrong,seed);
                compare(TerrainNoise.smeared(kind,seed,.125),wrong,seed); // scalar fallback unchanged
                compare(TerrainNoise.simplex(kind,seed,false),wrong,seed); // scalar fallback unchanged
                compare(TerrainNoise.fbm(kind,seed,-3,684.412,1),wrong,seed); // scalar fallback unchanged
            }
        if(negativeZero==0)throw new AssertionError("negative zero not covered");
        System.out.printf(Locale.ROOT,"last-cell noise owners: %d exact raw results, +zero=%d -zero=%d%n",
                checked,positiveZero,negativeZero);
    }
}
