package calcite.world;

import java.util.Map;

/** Surface ore interpolation must preserve scalar vs bulk at aligned points and raw float order elsewhere. */
public final class OreCornerReuseTest {
    public static void main(String[] args) {
        verify(4,8,4);
        verify(3,5,7);
        verifyChunkCorners();
    }

    private static void verify(int sx,int sy,int sz) {
        var definition=Map.of("type","minecraft:upscale","input","minecraft:overworld/depth",
                "x",axis(sx),"y",axis(sy),"z",axis(sz));
        var density=new OreDensity(null,null,OreCornerReuseTest::corner).read(definition,0);
        int[] offsets={0,0,0, -39,23,17, Integer.MIN_VALUE,Integer.MAX_VALUE,0, 0,0,0};
        for(int i=0;i<offsets.length;i+=3)
            for(int x=0;x<9;x++) for(int z=0;z<9;z++) for(int y=12;y>=-10;y--)
                for(boolean volume:new boolean[]{false,true}) {
                    int px=offsets[i]+x,py=offsets[i+1]+y,pz=offsets[i+2]+z;
                    float wanted=scalarGrid(sx,sy,sz,px,py,pz,volume);
                    float got=density.at(px,py,pz,volume);
                    if(Float.floatToRawIntBits(wanted)!=Float.floatToRawIntBits(got))
                        throw new AssertionError(px+","+py+","+pz+" volume="+volume+" expected="+wanted+" got="+got);
                }
    }

    private static void verifyChunkCorners() {
        var def=Map.of("type","minecraft:upscale","input","minecraft:overworld/depth",
                "x",axis(4),"y",axis(8),"z",axis(4));
        var scope=new OreDensity.ChunkScope();
        int[] calls={0};
        var density=new OreDensity(null,null,(x,y,z,bulk)->{
            if(bulk) calls[0]++;
            return corner(x,y,z,bulk);
        },scope).read(def,0);
        var generic=new OreDensity(null,null,OreCornerReuseTest::corner).read(def,0);
        int[][] chunks={{0,0},{16,-16},{-30_000_000,29_999_984},{-16,16},{0,0}};
        for(var origin:chunks) {
            scope.select(origin[0],origin[1]);
            calls[0]=0;
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=63;y>=-64;y--)
                for(boolean bulk:new boolean[]{true,false}) {
                    int bx=origin[0]+x,bz=origin[1]+z;
                    float actual=density.at(bx,y,bz,bulk), expected=generic.at(bx,y,bz,bulk);
                    if(Float.floatToRawIntBits(actual)!=Float.floatToRawIntBits(expected))
                        throw new AssertionError("stock ore cache changed bits at "+bx+","+y+","+bz);
                 }
            if(calls[0]!=5*5*17) throw new AssertionError("visits per chunk: "+calls[0]);
        }
    }

    private static Map<String,Object> axis(int size) {
        return Map.of("mode","interpolate_linear","cell_size",(long)size);
    }

    private static float corner(int x,int y,int z,boolean volume) {
        int mixed=x*2749^y*21559^z*35317;
        return ((mixed&65535)-32768)*(volume?0.00013f:-0.0019f);
    }

    private static float scalarGrid(int sx,int sy,int sz,int x,int y,int z,boolean volume) {
        int dx=Math.floorMod(x,sx),dy=Math.floorMod(y,sy),dz=Math.floorMod(z,sz);
        if((dx|dy|dz)==0)return corner(x,y,z,volume);
        int x0=x-dx,y0=y-dy,z0=z-dz;
        float wx=(float)dx/sx,wy=(float)dy/sy,wz=(float)dz/sz;
        float[] planes=new float[2];
        for(int h=0;h<2;h++) {
            int cy=y0+h*sy;
            float a=(1f-wx)*corner(x0,cy,z0,true)+wx*corner(x0+sx,cy,z0,true);
            float b=(1f-wx)*corner(x0,cy,z0+sz,true)+wx*corner(x0+sx,cy,z0+sz,true);
            planes[h]=(1f-wz)*a+wz*b;
        }
        return volume?planes[0]+(planes[1]-planes[0])*(1f/sy)*dy:(1f-wy)*planes[0]+wy*planes[1];
    }
}
