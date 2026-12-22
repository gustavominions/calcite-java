package calcite.world;

import java.util.Map;

public final class NearestDensityVolumeTest {
    public static void main(String[] args) {
        var child=new Input();
        var range=new TerrainNoise.Range(-1f,1f);
        var root=DensityExtended.upscale(new DirectDensitySlice.Root(7,range,child),
                Map.of("x",axis(4),"y",axis(8),"z",axis(3)));
        if(root.range()!=range) throw new AssertionError("nearest changed the range");
        var f=root.sampler();
        var aligned=new TerrainNoise.Volume(3,1,2,-12,-8,-6,8,117,3);
        check(child,f,aligned,aligned);
        check(child,f,new TerrainNoise.Volume(4,5,3,-9,-2,-4,7,5,4),
                new TerrainNoise.Volume(7,4,4,-12,-8,-6,4,8,3));
        check(child,f,new TerrainNoise.Volume(1,1,1,0,-1,0,300,5,12),
                new TerrainNoise.Volume(1,1,1,0,-8,0,4,8,3));
        check(child,f,new TerrainNoise.Volume(3,4,2,0,0,0,1,1,1),
                new TerrainNoise.Volume(1,1,1,0,0,0,4,8,3));
        for(int i=-20;i<20;i++)
            equal(child.sample(snap(i,4),snap(-i,8),snap(i*2,3)),f.sample(i,-i,i*2));
    }

    private static void check(Input child,DirectDensitySlice.Sampler f,TerrainNoise.Volume v,TerrainNoise.Volume input) {
        child.samples=0;
        f.beginVolume(v);
        if(!input.equals(child.volume) || child.samples!=input.size())
            throw new AssertionError("nearest cell grid: "+child.volume+" with "+child.samples+" samples");
        for(int iz=v.depth()-1;iz>=0;iz--) for(int ix=v.width()-1;ix>=0;ix--) for(int iy=v.height()-1;iy>=0;iy--) {
            int x=v.x()+ix*v.stepX(),y=v.y()+iy*v.stepY(),z=v.z()+iz*v.stepZ();
            equal(value(snap(x,4),snap(y,8),snap(z,3)),f.inVolume(x,y,z));
        }
        if(child.samples!=input.size()) throw new AssertionError("resampled a prepared cell");
        equal(child.sample(snap(415,4),snap(130,8),snap(12,3)),f.inVolume(415,130,12));
    }

    private static Map<String,Object> axis(long cell) { return Map.of("mode","nearest_neighbor","cell_size",cell); }
    private static int snap(int a,int cell) { return Math.floorDiv(a,cell)*cell; }
    private static float value(int x,int y,int z) {
        return switch((x+y+z)&3) {
            case 0 -> -0f;
            case 1 -> Float.intBitsToFloat(0x7fc00073);
            case 2 -> Float.NEGATIVE_INFINITY;
            default -> x-7f*y+z;
        };
    }
    private static void equal(float a,float b) {
        if(Float.floatToRawIntBits(a)!=Float.floatToRawIntBits(b)) throw new AssertionError(a+" != "+b);
    }

    private static final class Input implements DirectDensitySlice.Sampler {
        int samples;
        TerrainNoise.Volume volume;
        public void beginVolume(TerrainNoise.Volume v) { volume=v; }
        public float sample(int x,int y,int z) { return 17f*x-13f*y+3f*z-93f; }
        public float inVolume(int x,int y,int z) { samples++;return value(x,y,z); }
    }
}
