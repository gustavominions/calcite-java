package calcite.world;

public final class ProjectedDensityVolumeTest {
    private static final TerrainNoise.Volume OUT=new TerrainNoise.Volume(4,5,3,-9,-6,-13,3,2,4);

    public static void main(String[] args) {
        for(var first:DensityAxisSlice.Axis.values()) {
            check(first,null);
            for(var second:DensityAxisSlice.Axis.values()) check(first,second);
        }
    }

    private static void check(DensityAxisSlice.Axis first,DensityAxisSlice.Axis second) {
        var input=new Input();
        var range=new TerrainNoise.Range(-2f,2f);
        var root=first.compile(new DirectDensitySlice.Root(7,range,input),-19);
        int[] at={0,0,0};
        boolean[] fixed=new boolean[3];
        if(second!=null) {
            root=second.compile(root,21);
            at[second.ordinal()]=21;
            fixed[second.ordinal()]=true;
        }
        at[first.ordinal()]=-19; fixed[first.ordinal()]=true;
        int expectedAxes=(fixed[0]?0:1)|(fixed[1]?0:2)|(fixed[2]?0:4);
        if(root.axes()!=expectedAxes || root.range()!=range) throw new AssertionError("metadata");
        var s=root.sampler();
        s.beginVolume(OUT);
        var grid=new TerrainNoise.Volume(fixed[0]?1:OUT.width(),fixed[1]?1:OUT.height(),fixed[2]?1:OUT.depth(),
                fixed[0]?at[0]:OUT.x(),fixed[1]?at[1]:OUT.y(),fixed[2]?at[2]:OUT.z(),
                OUT.stepX(),OUT.stepY(),OUT.stepZ());
        if(!grid.equals(input.grid) || input.calls!=0) throw new AssertionError("projected grid or eager read");
        for(int iz=OUT.depth()-1;iz>=0;iz--) for(int ix=OUT.width()-1;ix>=0;ix--) for(int iy=OUT.height()-1;iy>=0;iy--) {
            int x=OUT.x()+ix*OUT.stepX(),y=OUT.y()+iy*OUT.stepY(),z=OUT.z()+iz*OUT.stepZ();
            input.filter=false;
            int a=fixed[0]?at[0]:x,b=fixed[1]?at[1]:y,c=fixed[2]?at[2]:z;
            raw(bits(a,b,c),s.inVolume(x,y,z));
            raw(bits(a,b,c),s.inVolume(x,y,z));
            raw(3*a-7*b+13*c,s.sample(x,y,z));
        }
        if(input.calls!=grid.size()) throw new AssertionError("expected "+grid.size()+" reads; got "+input.calls);
        // Reset even for the same shape: a new volume may have different child state.
        input.filter=true; s.beginVolume(OUT);
        try { s.inVolume(OUT.x(),OUT.y(),OUT.z());throw new AssertionError("stale plane"); }
        catch(IllegalStateException expected) {}
    }

    private static float bits(int a,int b,int c) {
        return switch((a+b+c)&3) {
            case 0 -> -0f;
            case 1 -> Float.intBitsToFloat(0x7fc0007f);
            case 2 -> Float.POSITIVE_INFINITY;
            default -> a/7f+b/13f+c;
        };
    }
    private static void raw(float expected,float result) {
        if(Float.floatToRawIntBits(expected)!=Float.floatToRawIntBits(result)) throw new AssertionError("float bits changed");
    }
    private static final class Input implements DirectDensitySlice.Sampler {
        int calls; boolean filter=true; TerrainNoise.Volume grid;
        public void beginVolume(TerrainNoise.Volume v) { grid=v; }
        public float sample(int x,int y,int z) { return 3*x-7*y+13*z; }
        public float inVolume(int x,int y,int z) {
            if(filter) throw new IllegalStateException("unselected cell");
            calls++; return bits(x,y,z);
        }
    }
}
