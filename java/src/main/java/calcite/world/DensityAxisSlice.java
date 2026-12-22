package calcite.world;

import java.util.List;
import java.util.Map;

/** One fixed coordinate over a bounded stock density expression. */
public final class DensityAxisSlice {
    private DensityAxisSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        var reader = new DensitySliceReader(input, true);
        var result = DirectDensitySlice.run(input, blobs, "axis slice density", reader::axisSlice);
        return new Result(result.output(), result.blobs());
    }

    enum Axis {
        X(1), Y(2), Z(4);

        private final int bit;
        Axis(int bit) { this.bit = bit; }

        static Axis named(Object name) {
            if ("x".equals(name)) return X;
            if ("y".equals(name)) return Y;
            if ("z".equals(name)) return Z;
            throw new IllegalArgumentException("expected a stock axis");
        }

        DirectDensitySlice.Root compile(DirectDensitySlice.Root child, int at) {
            var sampler=child.sampler();
            int fixed=bit, x=this==X?at:0, y=this==Y?at:0, z=this==Z?at:0;
            if(sampler instanceof Projected old &&
                    (this==X && old.fixed==Z.bit || this==Z && old.fixed==X.bit)) {
                if(this==X) z=old.z; else x=old.x;
                fixed=X.bit|Z.bit;
                sampler=old.child;
            }
            return new DirectDensitySlice.Root(child.axes() & ~bit,child.range(),new Projected(sampler,fixed,x,y,z));
        }
    }

    // A sliced volume repeats one input plane (or one Y line for the paired X/Z opcode).
    private static final class Projected implements DirectDensitySlice.Sampler {
        final DirectDensitySlice.Sampler child;
        final int fixed,x,y,z;
        private TerrainNoise.Volume plane;
        private float[] values;
        private boolean[] present;

        Projected(DirectDensitySlice.Sampler child,int fixed,int x,int y,int z) {
            this.child=child;this.fixed=fixed;this.x=x;this.y=y;this.z=z;
        }

        @Override public float sample(int bx,int by,int bz) {
            return child.sample((fixed&1)!=0?x:bx,(fixed&2)!=0?y:by,(fixed&4)!=0?z:bz);
        }

        @Override public void beginVolume(TerrainNoise.Volume v) {
            plane=null; values=null; present=null;
            var next=new TerrainNoise.Volume((fixed&1)!=0?1:v.width(),(fixed&2)!=0?1:v.height(),(fixed&4)!=0?1:v.depth(),
                    (fixed&1)!=0?x:v.x(),(fixed&2)!=0?y:v.y(),(fixed&4)!=0?z:v.z(),v.stepX(),v.stepY(),v.stepZ());
            child.beginVolume(next);
            if(next.size()!=v.size()) {
                values=new float[next.size()]; present=new boolean[next.size()]; plane=next;
            }
        }

        @Override public float inVolume(int bx,int by,int bz) {
            if((fixed&1)!=0) bx=x;
            if((fixed&2)!=0) by=y;
            if((fixed&4)!=0) bz=z;
            if(plane!=null) {
                int ix=(fixed&1)!=0?0:index(bx,plane.x(),plane.width(),plane.stepX());
                int iy=(fixed&2)!=0?0:index(by,plane.y(),plane.height(),plane.stepY());
                int iz=(fixed&4)!=0?0:index(bz,plane.z(),plane.depth(),plane.stepZ());
                if(ix>=0 && iy>=0 && iz>=0) {
                    int at=(iz*plane.width()+ix)*plane.height()+iy;
                    // A masked branch only requests active cells; an unread cell must not throw.
                    if(!present[at]) { values[at]=child.inVolume(bx,by,bz); present[at]=true; }
                    return values[at];
                }
            }
            return child.inVolume(bx,by,bz);
        }

        private static int index(int at,int min,int count,int step) {
            long d=(long)at-min;
            if(d<0 || d%step!=0 || d/step>=count) return -1;
            return (int)(d/step);
        }
    }
}
