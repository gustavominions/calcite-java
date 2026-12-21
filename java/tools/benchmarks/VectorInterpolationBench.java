import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorSpecies;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;

/** Detached exact-order interpolation experiment. Compile with jdk.incubator.vector. */
public final class VectorInterpolationBench {
    private static final VectorSpecies<Float> SPECIES=FloatVector.SPECIES_PREFERRED;
    private static volatile float sink;

    private static void scalar(float[][] c,float[] x,float[] y,float[] z,float[] out) {
        for(int i=0;i<out.length;i++) {
            float a=(1f-x[i])*c[0][i]+x[i]*c[1][i], b=(1f-x[i])*c[2][i]+x[i]*c[3][i];
            float d=(1f-x[i])*c[4][i]+x[i]*c[5][i], e=(1f-x[i])*c[6][i]+x[i]*c[7][i];
            float low=(1f-z[i])*a+z[i]*b, high=(1f-z[i])*d+z[i]*e;
            out[i]=low+(high-low)*y[i];
        }
    }

    private static void vector(float[][] c,float[] x,float[] y,float[] z,float[] out) {
        int i=0, bound=SPECIES.loopBound(out.length);
        for(;i<bound;i+=SPECIES.length()) {
            var vx=FloatVector.fromArray(SPECIES,x,i);
            var vy=FloatVector.fromArray(SPECIES,y,i);
            var vz=FloatVector.fromArray(SPECIES,z,i);
            var ix=FloatVector.broadcast(SPECIES,1f).sub(vx);
            var iz=FloatVector.broadcast(SPECIES,1f).sub(vz);
            var a=ix.mul(FloatVector.fromArray(SPECIES,c[0],i)).add(vx.mul(FloatVector.fromArray(SPECIES,c[1],i)));
            var b=ix.mul(FloatVector.fromArray(SPECIES,c[2],i)).add(vx.mul(FloatVector.fromArray(SPECIES,c[3],i)));
            var d=ix.mul(FloatVector.fromArray(SPECIES,c[4],i)).add(vx.mul(FloatVector.fromArray(SPECIES,c[5],i)));
            var e=ix.mul(FloatVector.fromArray(SPECIES,c[6],i)).add(vx.mul(FloatVector.fromArray(SPECIES,c[7],i)));
            var low=iz.mul(a).add(vz.mul(b));
            var high=iz.mul(d).add(vz.mul(e));
            low.add(high.sub(low).mul(vy)).intoArray(out,i);
        }
        if(i<out.length) {
            // The scalar tail uses the same operations and rounding order.
            for(;i<out.length;i++) {
                float a=(1f-x[i])*c[0][i]+x[i]*c[1][i], b=(1f-x[i])*c[2][i]+x[i]*c[3][i];
                float d=(1f-x[i])*c[4][i]+x[i]*c[5][i], e=(1f-x[i])*c[6][i]+x[i]*c[7][i];
                float low=(1f-z[i])*a+z[i]*b, high=(1f-z[i])*d+z[i]*e;
                out[i]=low+(high-low)*y[i];
            }
        }
    }

    public static void main(String[] args) {
        int n=(1<<20)+3;
        var random=new Random(42);
        float[][] c=new float[8][n];
        float[] x=new float[n],y=new float[n],z=new float[n],a=new float[n],b=new float[n];
        for(int i=0;i<n;i++) {
            for(int k=0;k<8;k++) c[k][i]=i%1024==0?(k%2==0?0f:-0f):random.nextFloat()*2-1;
            x[i]=random.nextFloat(); y[i]=random.nextFloat(); z[i]=random.nextFloat();
        }
        scalar(c,x,y,z,a); vector(c,x,y,z,b);
        for(int i=0;i<n;i++) if(Float.floatToRawIntBits(a[i])!=Float.floatToRawIntBits(b[i]))
            throw new AssertionError("different float bits at "+i);
        long[] s=new long[16],v=new long[16];
        for(int r=0;r<24;r++) for(int j=0;j<2;j++) {
            boolean useVector=((r+j)&1)!=0;
            long start=System.nanoTime();
            if(useVector) vector(c,x,y,z,b); else scalar(c,x,y,z,a);
            long elapsed=System.nanoTime()-start;
            sink=useVector?b[r]:a[r];
            if(r>=8) (useVector?v:s)[r-8]=elapsed;
        }
        Arrays.sort(s); Arrays.sort(v);
        System.out.printf(Locale.ROOT,"lanes=%d scalar_ms=%.3f vector_ms=%.3f exact_values=%d%n",
                SPECIES.length(),(s[7]+s[8])/2e6,(v[7]+v[8])/2e6,n);
    }
}
