package calcite.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Cubic multipoint density splines, including nested values and endpoint extension. */
final class DensitySpline {
    private DensitySpline() {}
    private record Bounds(float lo,float hi) {}
    private record Point(float location,Curve value,float derivative) {}

    private interface Curve {
        float sample(int x,int y,int z,boolean volume);
        int axes();
        Bounds bounds();
    }

    static DirectDensitySlice.Root read(Object raw,Function<Object,DirectDensitySlice.Root> density) {
        Curve curve=curve(raw,density,0);
        Bounds b=curve.bounds();
        TerrainNoise.Range range=b==null?null:new TerrainNoise.Range(b.lo,b.hi);
        return new DirectDensitySlice.Root(curve.axes(),range,new DirectDensitySlice.Sampler() {
            public float sample(int x,int y,int z){return curve.sample(x,y,z,false);}
            public float inVolume(int x,int y,int z){return curve.sample(x,y,z,true);}
        });
    }

    private static float number(Object raw) {
        if (raw instanceof Number n) return n.floatValue();
        if (raw instanceof Boolean b) return b?1:0;
        throw new IllegalArgumentException("expected spline number");
    }

    private static Curve curve(Object raw,Function<Object,DirectDensitySlice.Root> density,int depth) {
        if (depth>16) throw new IllegalArgumentException("spline exceeds depth limit");
        if (raw instanceof Number || raw instanceof Boolean) {
            float v=number(raw);
            return new Curve() {
                public float sample(int x,int y,int z,boolean volume){return v;}
                public int axes(){return 0;}
                public Bounds bounds(){return Float.isNaN(v)?null:new Bounds(v,v);}
            };
        }
        if (!(raw instanceof Map<?,?> m) || !(m.get("points") instanceof List<?> points)
                || points.isEmpty() || points.size()>256)
            throw new IllegalArgumentException("expected spline coordinate and points");
        var coordinate=density.apply(m.get("coordinate"));
        var list=new ArrayList<Point>();
        int axes=coordinate.axes();
        for (var p:points) {
            if (!(p instanceof Map<?,?> point)) throw new IllegalArgumentException("expected spline point");
            var value=curve(point.get("value"),density,depth+1);
            list.add(new Point(number(point.get("location")),value,number(point.get("derivative"))));
            axes|=value.axes();
        }
        int allAxes=axes;
        var p=List.copyOf(list);
        Bounds bounds=bounds(coordinate.range(),p);
        return new Curve() {
            public int axes(){return allAxes;}
            public Bounds bounds(){return bounds;}
            public float sample(int x,int y,int z,boolean volume) {
                var s=coordinate.sampler();
                float at=volume?s.inVolume(x,y,z):s.sample(x,y,z);
                if (Float.isNaN(at)) return Float.NaN;
                int last=p.size()-1;
                if (at<=p.getFirst().location) return extend(p.getFirst(),at,x,y,z,volume);
                if (at>=p.getLast().location) return extend(p.getLast(),at,x,y,z,volume);
                int right=1;
                while (right<last && !(at<p.get(right).location)) right++;
                var a=p.get(right-1);var b=p.get(right);
                float y1=a.value.sample(x,y,z,volume),y2=b.value.sample(x,y,z,volume);
                float dx=b.location-a.location,dy=y2-y1,t=(at-a.location)/dx;
                float c1=a.derivative*dx-dy,c2=-b.derivative*dx+dy;
                return (y1+t*dy)+t*(1-t)*(c1+t*(c2-c1));
            }
        };
    }

    private static float extend(Point p,float at,int x,int y,int z,boolean volume) {
        float v=p.value.sample(x,y,z,volume);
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
