package calcite.world;

// Port of pinned Calcite's world.environment clock curves (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Binary32 timeline interpolation, with Java-compatible elementary functions. */
final class EnvironmentEasing {
    private static final double SIN_SCALE = 10430.378350470453;

    @FunctionalInterface interface Curve { float at(float x); }

    private enum Ease implements Curve {
        CONSTANT, LINEAR, IN_BACK, IN_BOUNCE, IN_CIRC, IN_CUBIC, IN_ELASTIC, IN_EXPO, IN_QUAD, IN_QUART, IN_QUINT, IN_SINE,
        IN_OUT_BACK, IN_OUT_BOUNCE, IN_OUT_CIRC, IN_OUT_CUBIC, IN_OUT_ELASTIC, IN_OUT_EXPO, IN_OUT_QUAD,
        IN_OUT_QUART, IN_OUT_QUINT, IN_OUT_SINE, OUT_BACK, OUT_BOUNCE, OUT_CIRC, OUT_CUBIC, OUT_ELASTIC,
        OUT_EXPO, OUT_QUAD, OUT_QUART, OUT_QUINT, OUT_SINE;

        @Override public float at(float x) {
            double d = x;
            return switch (this) {
                case CONSTANT -> 0.0f;
                case LINEAR -> x;
                case IN_BACK -> x*x*(2.70158f*x-1.70158f);
                case IN_BOUNCE -> 1.0f-bounce(1.0f-x);
                case IN_CIRC -> (float)-StrictMath.sqrt(1.0f-x*x)+1.0f;
                case IN_CUBIC -> x*x*x;
                case IN_ELASTIC -> x==0.0f || x==1.0f ? x : (float)(-pow(2.0,10.0*d-10.0)*StrictMath.sin((d*10.0-10.75)*2.094395160675049));
                case IN_EXPO -> x==0.0f ? 0.0f : (float)pow(2.0,10.0*d-10.0);
                case IN_QUAD -> x*x;
                case IN_QUART -> square(square(x));
                case IN_QUINT -> square(square(x))*x;
                case IN_SINE -> 1.0f-cos(x*1.5707964f);
                case IN_OUT_BACK -> {
                    if (x<0.5f) yield 4.0f*x*x*(7.189819f*x-2.5949094f)/2.0f;
                    float t = 2.0f*x-2.0f;
                    yield (t*t*(3.5949094f*t+2.5949094f)+2.0f)/2.0f;
                }
                case IN_OUT_BOUNCE -> x<0.5f ? (1.0f-bounce(1.0f-2.0f*x))/2.0f : (1.0f+bounce(2.0f*x-1.0f))/2.0f;
                case IN_OUT_CIRC -> x<0.5f ? (float)((1.0-StrictMath.sqrt(1.0-pow(2.0*d,2.0)))/2.0)
                        : (float)((StrictMath.sqrt(1.0-pow(-2.0*d+2.0,2.0))+1.0)/2.0);
                case IN_OUT_CUBIC -> x<0.5f ? 4.0f*(x*x*x) : (float)(1.0-pow(-2.0*d+2.0,3.0)/2.0);
                case IN_OUT_ELASTIC -> {
                    if (x==0.0f || x==1.0f) yield x;
                    double s = StrictMath.sin((20.0*d-11.125)*1.3962634801864624);
                    yield x<0.5f ? (float)(-(pow(2.0,20.0*d-10.0)*s/2.0)) : (float)(pow(2.0,-20.0*d+10.0)*s/2.0+1.0);
                }
                case IN_OUT_EXPO -> x<0.5f ? (x==0.0f ? 0.0f : (float)(pow(2.0,20.0*d-10.0)/2.0))
                        : (x==1.0f ? 1.0f : (float)((2.0-pow(2.0,-20.0*d+10.0))/2.0));
                case IN_OUT_QUAD -> x<0.5f ? 2.0f*square(x) : (float)(1.0-pow(-2.0*d+2.0,2.0)/2.0);
                case IN_OUT_QUART -> x<0.5f ? 8.0f*square(square(x)) : (float)(1.0-pow(-2.0*d+2.0,4.0)/2.0);
                case IN_OUT_QUINT -> d<0.5 ? 16.0f*x*x*x*x*x : (float)(1.0-pow(-2.0*d+2.0,5.0)/2.0);
                case IN_OUT_SINE -> -(cos(3.1415927f*x)-1.0f)/2.0f;
                case OUT_BACK -> 1.0f+2.70158f*cube(x-1.0f)+1.70158f*square(x-1.0f);
                case OUT_BOUNCE -> bounce(x);
                case OUT_CIRC -> (float)StrictMath.sqrt(1.0f-square(x-1.0f));
                case OUT_CUBIC -> 1.0f-cube(1.0f-x);
                case OUT_ELASTIC -> x==0.0f || x==1.0f ? x : (float)(pow(2.0,-10.0*d)*StrictMath.sin((d*10.0-0.75)*2.094395160675049)+1.0);
                case OUT_EXPO -> x==1.0f ? 1.0f : 1.0f-(float)pow(2.0,-10.0*d);
                case OUT_QUAD -> 1.0f-square(1.0f-x);
                case OUT_QUART -> 1.0f-square(square(1.0f-x));
                case OUT_QUINT -> 1.0f-(float)pow(1.0-d,5.0);
                case OUT_SINE -> sin(x*1.5707964f);
            };
        }
    }

    private EnvironmentEasing() {}

    static Curve parse(Object value) {
        if (value instanceof String name) return Ease.valueOf(name.toUpperCase(Locale.ROOT));
        if (value instanceof Map<?,?> map && map.get("cubic_bezier") instanceof List<?> p && p.size()==4) {
            float x1=EnvironmentAttributes.number(p.get(0)), x2=EnvironmentAttributes.number(p.get(2));
            if (!(x1>=0.0f && x1<=1.0f && x2>=0.0f && x2<=1.0f))
                throw new IllegalArgumentException("invalid cubic Bézier x control");
            var x = Cubic.controls(x1,x2);
            var y = Cubic.controls(EnvironmentAttributes.number(p.get(1)), EnvironmentAttributes.number(p.get(3)));
            return at -> y.at(solve(x,at));
        }
        if (value == null) return Ease.LINEAR;
        throw new IllegalArgumentException("invalid easing");
    }

    private record Cubic(float a,float b,float c) implements Curve {
        static Cubic controls(float p1,float p2) {
            return new Cubic(3.0f*p1-3.0f*p2+1.0f,-6.0f*p1+3.0f*p2,3.0f*p1);
        }
        public float at(float t) { return ((a*t+b)*t+c)*t; }
        float slope(float t) { return (3.0f*a*t+2.0f*b)*t+c; }
    }

    private static float solve(Cubic curve,float x) {
        float t=x;
        for (int i=0;i<4;i++) {
            float off=curve.at(t)-x;
            if (Math.abs(off)<0.00001f) return t;
            float slope=curve.slope(t);
            if (slope<0.00001f) break;
            t-=Math.min(Math.max(off/slope,-0.25f),0.25f);
        }
        float lo=0.0f, hi=1.0f, mid=t;
        for (int i=0;i<128 && lo<hi;i++) {
            float off=curve.at(mid)-x;
            if (Math.abs(off)<0.00001f) return mid;
            if (off<0.0f) lo=mid; else hi=mid;
            float next=(lo+hi)/2.0f;
            if (next==mid) return mid;
            mid=next;
        }
        return mid;
    }

    private static float bounce(float x) {
        if (x<0.36363637f) return 7.5625f*square(x);
        if (x<0.72727275f) return 7.5625f*square(x-0.54545456f)+0.75f;
        if ((double)x<0.9090909090909091) return 7.5625f*square(x-0.8181818f)+0.9375f;
        return 7.5625f*square(x-0.95454544f)+0.984375f;
    }

    private static double pow(double x,double y) { return StrictMath.pow(x,y); }
    private static float square(float x) { return x*x; }
    private static float cube(float x) { return x*x*x; }
    private static float sin(double angle) {
        float value=Table.SINE[(int)(long)(Math.abs(angle)*SIN_SCALE+0.5)&65535];
        return angle>=0.0 ? value : -value;
    }
    private static float cos(double angle) {
        return Table.SINE[(int)(long)(Math.abs(angle)*SIN_SCALE+16384.0+0.5)&65535];
    }
    private static final class Table {
        private static final float[] SINE = table();
        private static float[] table() {
            var t=new float[65536];
            for (int i=0;i<t.length;i++) t[i]=(float)StrictMath.sin(i/SIN_SCALE);
            t[0]=0.0f;t[16384]=1.0f;t[32768]=0.0f;t[49152]=-1.0f;
            return t;
        }
    }
}
