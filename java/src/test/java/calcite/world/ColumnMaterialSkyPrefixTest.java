package calcite.world;
public final class ColumnMaterialSkyPrefixTest {
    public static void main(String[] args){
        int checked=0,raw=0,sky=0,cut=0,unchanged=0,empty=0;
        int[][] ranges={{-64,384},{-64,192},{128,192},{256,64},{296,16},{-64,16},{32,160}};
        for(long seed:new long[]{0,1,-1,Long.MIN_VALUE,Long.MAX_VALUE,-7365753926806909212L,0x8249efbc32142L}){
            var density=new TerrainDensity("overworld",seed);
            long state=123456781;
            for(int k=0;k<80;k++){
                state=state*6364136223846793005L+1;
                int x=(int)(state>>32)%29000000;state=state*6364136223846793005L+1;int z=(int)(state>>32)%29000000;
                if(k<16){x=(k%4)-1;z=(k/4)-1;}
                if(k==16){x=29_999_984;z=-30_000_000;}
                int[] r=ranges[k%ranges.length];int low=r[0],height=r[1],top=low+height;
                var v=new TerrainNoise.Volume(1,height,1,x,low,z,1,1,1);
                var a=new TerrainAquifer(density,seed,63,0,9,10,1,x,low,z,x,top-1,z);
                var prefix=density.stockColumnMaterialPrefix(density.context(),v,a.signOnlySkyFloor());
                var full=density.densityForBaseTerrain(density.context(),v);
                if(prefix==null||full.length!=height||prefix.length>height)throw new AssertionError("shape");
                if(prefix.length==0)empty++;
                if(prefix.length<height)cut++;else unchanged++;
                for(int y=0;y<height;y++){
                    if(y<prefix.length) {
                        if(Float.floatToRawIntBits(full[y])!=Float.floatToRawIntBits(prefix[y]))throw new AssertionError("raw "+seed+" "+x+" "+y+" "+z);
                        raw++;
                    } else {
                        if(low+y<a.signOnlySkyFloor()||!Float.isFinite(full[y])||full[y]>0f||a.substance(x,low+y,z,full[y])!=0||a.marksFluid())
                            throw new AssertionError("sky "+seed+" "+x+" "+y+" "+z);
                        sky++;
                    }
                }
                checked++;
            }
        }
        System.out.println("columns="+checked+" withSky="+cut+" uncut="+unchanged+" empty="+empty+" rawPrefix="+raw+" exactSky="+sky);
    }
}
