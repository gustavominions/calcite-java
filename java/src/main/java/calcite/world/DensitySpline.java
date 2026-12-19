package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Cubic multipoint density splines, including nested values and endpoint extension. */
final class DensitySpline {
    private DensitySpline() {}
    private record Bounds(float lo,float hi) {}
    private record Point(float location,Curve value,float derivative) {}
    private record Coordinate(int slot,DirectDensitySlice.Root root) {}

    @FunctionalInterface
    private interface Coordinates {
        float read(Coordinate coordinate);
    }

    private interface Curve {
        float sample(Coordinates input);
        int axes();
        Bounds bounds();
    }

    static DirectDensitySlice.Root read(Object raw,Function<Object,DirectDensitySlice.Root> density) {
        var coordinates=new HashMap<Object,Coordinate>();
        Curve curve=curve(raw,key->coordinates.computeIfAbsent(key,k->new Coordinate(coordinates.size(),density.apply(k))),0);
        Bounds b=curve.bounds();
        TerrainNoise.Range range=b==null?null:new TerrainNoise.Range(b.lo,b.hi);
        int slots=coordinates.size();
        return DensityExtended.projectUniformAxes(new DirectDensitySlice.Root(curve.axes(),range,new DirectDensitySlice.Sampler() {
            private TerrainNoise.Volume outputVolume;
            private float[] output;

            @Override public float sample(int x,int y,int z) {
                var values=new float[slots];
                Arrays.fill(values,Float.NaN);
                return curve.sample(c->{
                    if(Float.isNaN(values[c.slot])) values[c.slot]=c.root.sampler().sample(x,y,z);
                    return values[c.slot];
                });
            }

            @Override public void beginVolume(TerrainNoise.Volume v) {
                var input=new VolumeCoordinates(v,slots);
                var values=new float[v.size()];
                for(int i=0;i<values.length;i++) {
                    input.index=i;
                    values[i]=curve.sample(input);
                }
                outputVolume=v;
                output=values;
            }

            @Override public float inVolume(int x,int y,int z) {
                int index=volumeIndex(outputVolume,x,y,z);
                return index<0?sample(x,y,z):output[index];
            }
        }));
    }

    private static int volumeIndex(TerrainNoise.Volume v,int x,int y,int z) {
        if(v==null) return -1;
        long dx=(long)x-v.x(),dy=(long)y-v.y(),dz=(long)z-v.z();
        if(dx<0||dy<0||dz<0||dx%v.stepX()!=0||dy%v.stepY()!=0||dz%v.stepZ()!=0) return -1;
        dx/=v.stepX();dy/=v.stepY();dz/=v.stepZ();
        if(dx>=v.width()||dy>=v.height()||dz>=v.depth()) return -1;
        return (int)((dz*v.width()+dx)*v.height()+dy);
    }

    private static final class VolumeCoordinates implements Coordinates {
        private final TerrainNoise.Volume volume;
        private final float[][] buffers;
        private int index, allocated;

        VolumeCoordinates(TerrainNoise.Volume volume,int slots) {
            this.volume=volume;
            buffers=new float[slots][];
        }

        @Override public float read(Coordinate coordinate) {
            var values=buffers[coordinate.slot];
            if(values==null) {
                int size=volume.size();
                allocated+=size;
                if(allocated>4_194_304) throw new UnsupportedOperationException("spline coordinate buffers exceed density limit");
                var sampler=coordinate.root.sampler();
                sampler.beginVolume(volume);
                values=new float[size];
                int i=0;
                for(int z=0;z<volume.depth();z++) for(int x=0;x<volume.width();x++) for(int y=0;y<volume.height();y++)
                    values[i++]=sampler.inVolume(volume.x()+x*volume.stepX(),volume.y()+y*volume.stepY(),volume.z()+z*volume.stepZ());
                buffers[coordinate.slot]=values;
            }
            return values[index];
        }
    }

    private static float number(Object raw) {
        if (raw instanceof Number n) return n.floatValue();
        if (raw instanceof Boolean b) return b?1:0;
        throw new IllegalArgumentException("expected spline number");
    }

    private static Curve curve(Object raw,Function<Object,Coordinate> density,int depth) {
        if (depth>16) throw new IllegalArgumentException("spline exceeds depth limit");
        if (raw instanceof Number || raw instanceof Boolean) {
            float v=number(raw);
            return new Curve() {
                public float sample(Coordinates input){return v;}
                public int axes(){return 0;}
                public Bounds bounds(){return Float.isNaN(v)?null:new Bounds(v,v);}
            };
        }
        if (!(raw instanceof Map<?,?> m) || !(m.get("points") instanceof List<?> points)
                || points.isEmpty() || points.size()>256)
            throw new IllegalArgumentException("expected spline coordinate and points");
        var coordinate=density.apply(m.get("coordinate"));
        var list=new ArrayList<Point>();
        int axes=coordinate.root.axes();
        for (var p:points) {
            if (!(p instanceof Map<?,?> point)) throw new IllegalArgumentException("expected spline point");
            var value=curve(point.get("value"),density,depth+1);
            list.add(new Point(number(point.get("location")),value,number(point.get("derivative"))));
            axes|=value.axes();
        }
        int allAxes=axes;
        var p=List.copyOf(list);
        Bounds bounds=bounds(coordinate.root.range(),p);
        return new Curve() {
            public int axes(){return allAxes;}
            public Bounds bounds(){return bounds;}
            public float sample(Coordinates input) {
                float at=input.read(coordinate);
                if (Float.isNaN(at)) return Float.NaN;
                int last=p.size()-1;
                if (at<=p.getFirst().location) return extend(p.getFirst(),at,input);
                if (at>=p.getLast().location) return extend(p.getLast(),at,input);
                int right=1;
                while (right<last && !(at<p.get(right).location)) right++;
                var a=p.get(right-1);var b=p.get(right);
                float y1=a.value.sample(input),y2=b.value.sample(input);
                float dx=b.location-a.location,dy=y2-y1,t=(at-a.location)/dx;
                float c1=a.derivative*dx-dy,c2=-b.derivative*dx+dy;
                return (y1+t*dy)+t*(1-t)*(c1+t*(c2-c1));
            }
        };
    }

    private static float extend(Point p,float at,Coordinates input) {
        float v=p.value.sample(input);
        return p.derivative==0?v:v+p.derivative*(at-p.location);
    }

    private static Bounds bounds(TerrainNoise.Range coordinate,List<Point> points) {
        if (coordinate==null) return null;
        float lo=Float.POSITIVE_INFINITY,hi=Float.NEGATIVE_INFINITY;
        var first=points.getFirst();var last=points.getLast();
        if (coordinate.min()<first.location) {
            var b=first.value.bounds();
            if (b==null) return null;
            float a=extendRange(coordinate.min(),first,b.lo),c=extendRange(coordinate.min(),first,b.hi);
            lo=Math.min(lo,Math.min(a,c));hi=Math.max(hi,Math.max(a,c));
        }
        if (coordinate.max()>last.location) {
            var b=last.value.bounds();
            if (b==null) return null;
            float a=extendRange(coordinate.max(),last,b.lo),c=extendRange(coordinate.max(),last,b.hi);
            lo=Math.min(lo,Math.min(a,c));hi=Math.max(hi,Math.max(a,c));
        }
        for (var p:points) {
            var b=p.value.bounds();
            if (b==null) return null;
            lo=Math.min(lo,b.lo);hi=Math.max(hi,b.hi);
        }
        for (int i=1;i<points.size();i++) {
            var a=points.get(i-1);var b=points.get(i);
            if (a.derivative==0&&b.derivative==0) continue;
            var r1=a.value.bounds();var r2=b.value.bounds();
            float dx=b.location-a.location,p1=a.derivative*dx,p2=b.derivative*dx;
            float minA=p1-r2.hi+r1.lo,maxA=p1-r2.lo+r1.hi;
            float minB=-p2+r2.lo-r1.hi,maxB=-p2+r2.hi-r1.lo;
            lo=Math.min(lo,Math.min(r1.lo,r2.lo)+.25f*Math.min(minA,minB));
            hi=Math.max(hi,Math.max(r1.hi,r2.hi)+.25f*Math.max(maxA,maxB));
        }
        if(Float.isNaN(lo)||Float.isNaN(hi))
            throw new DensityCompileRejection("IllegalArgumentException",
                    "Bounds cannot include NaN ["+lo+"; "+hi+"]: use Interval.NaI explicitly");
        return hi<lo?null:new Bounds(lo,hi);
    }

    private static float extendRange(float at,Point p,float value) {
        return p.derivative==0?value:value+p.derivative*(at-p.location);
    }
}
