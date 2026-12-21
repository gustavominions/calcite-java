package calcite.world;

/** Compare the lazy tile to the original single-height bulk interpolation. */
public final class SurfaceTileTest {
    public static void main(String[] args) {
        int count=0;
        for(String settings:new String[]{"overworld","amplified","large_biomes","nether","end"})
            for(long seed:new long[]{0L,42L,-9093333L,Long.MIN_VALUE,Long.MAX_VALUE}) {
                var router=new ClimateRouter(settings,seed,true);
                for(int[] origin:new int[][]{{0,0},{-16,-32},{240,96},{-30_000_000,29_999_984},
                        {17,-15},{Integer.MAX_VALUE-15,Integer.MIN_VALUE},{-64,112}}) {
                    int bx=origin[0],bz=origin[1];
                    var context=router.context();
                    var reference=router.context();
                    var a=new Blend(); var b=new Blend();
                    if(bx==-64) { context.blendAccess(a); reference.blendAccess(b); }
                    var tile=router.new SurfaceTile(context,bx,bz);
                    var v=new TerrainNoise.Volume(16,1,16,bx,0,bz,1,1,1);
                    for(int i=0;i<256;i++) {
                        int index=(i*137+73)&255;
                        int x=bx+(index&15),z=bz+(index>>4);
                        float expected=router.terrainBulkValue(reference,7,x,0,z,v);
                        float actual=tile.at(x,z);
                        if(Float.floatToRawIntBits(expected)!=Float.floatToRawIntBits(actual))
                            throw new AssertionError(settings+" "+seed+" "+x+" "+z);
                        count++;
                    }
                    if(a.calls!=b.calls)throw new AssertionError("blend callbacks changed");
                }
            }
        System.out.println("Surface tiles matched "+count+" raw samples");
    }
    private static final class Blend implements ClimateRouter.BlendAccess {
        int calls;
        public float alpha(int x,int z) { calls++; return 0.5f; }
        public float offset(int x,int z) { calls++; return 0.125f; }
        public float density(int x,int y,int z,float value) { calls++; return value*0.75f; }
    }
}
