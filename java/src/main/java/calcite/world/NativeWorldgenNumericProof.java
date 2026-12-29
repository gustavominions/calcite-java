package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** CPU mathematical reference of D2619 gpu.proof, independent of any GPU,
 * OpenCL kernel, helper process or terrain admission. */
public final class NativeWorldgenNumericProof {
    private NativeWorldgenNumericProof(){}
    public static final int COUNT=6000, ASK_BYTES=COUNT*3*Long.BYTES, ANSWER_BYTES=COUNT*12*Long.BYTES;
    private static ByteBuffer little(byte[] data){return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);}

    private static double[] edges() {
        double[] initial={0.0,-0.0,1.0,-1.0,0.5,1.5,2.5,-2.5,3.0,0.1,1.0/3.0,-13.0,
            0.3660254037844386,33554432.0,16777215.999999998,-16777215.999999998,16777217.0,
            4503599627370497.0,2147483647.0,2147483648.0,-2147483648.0,-2147483649.0};
        long[] doubles={1,0x000fffffffffffffL,0x0010000000000000L,0x7fefffffffffffffL,
            0x3ff0000000000001L,0x3fefffffffffffffL,0x7ff0000000000000L,0xfff0000000000000L,0x7ff8000000000000L};
        int[] floats={1,0x007fffff,0x00800000,0x7f7fffff,0x3f800001};
        long[] halfway={0x3ff0000010000000L,0x3ff0000030000000L,0x3ff0000010000001L,0x47effffff0000000L,0x47efffffefffffffL};
        double[] out=Arrays.copyOf(initial,initial.length+doubles.length+floats.length*3+halfway.length);
        int p=initial.length;
        for(long q:doubles)out[p++]=Double.longBitsToDouble(q);
        for(int q:floats){double f=Float.intBitsToFloat(q);out[p++]=f;out[p++]=f*.5;out[p++]=f*1.5;}
        for(long q:halfway)out[p++]=Double.longBitsToDouble(q);
        return out;
    }
    private static long mix(long z) {
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static void append(ByteBuffer out,double a,double b) {
        long aa=Double.doubleToRawLongBits(a),bb=Double.doubleToRawLongBits(b);
        out.putLong(aa);
        out.putLong(bb);
        // The pinned release Calx d41d6e11/x86-64-v3 oracle evaluates
        // the rounded negative product as a * (-b). IEEE leaves NaN
        // payload/sign selection to the implementation, so reproduce
        // this corpus explicitly instead of depending on a JVM's JIT.
        long product;
        if(Double.isNaN(a))product=aa|0x0008000000000000L;
        else if(Double.isNaN(b))product=(bb^Long.MIN_VALUE)|0x0008000000000000L;
        else if((a==0.0&&Double.isInfinite(b))||(b==0.0&&Double.isInfinite(a)))product=0xfff8000000000000L;
        else product=Double.doubleToRawLongBits(-(a*b));
        out.putLong(product);
    }

    /** Exact question layout, including the native independently rounded
     * product before negation. The same seed fills all 64-bit words. */
    public static byte[] questions() {
        var out=little(new byte[ASK_BYTES]);double[] near=edges();
        for(double a:near)for(double b:near)append(out,a,b);
        long at=2619;
        while(out.hasRemaining()){
            long scale=((out.position()/8)&1)==0?0x3f60000000000000L:0;
            long mask=scale==0?-1L:0x814fffffffffffffL;
            at+=0x9e3779b97f4a7c15L;double a=Double.longBitsToDouble((mix(at)&mask)+scale);
            at+=0x9e3779b97f4a7c15L;double b=Double.longBitsToDouble((mix(at)&mask)+scale);
            append(out,a,b);
        }
        return out.array();
    }

    private static long wide(double n){return Double.doubleToLongBits(n);}
    private static long narrow(float n){return Integer.toUnsignedLong(Float.floatToIntBits(n));}
    private static long pair(int low,int high){return Integer.toUnsignedLong(low)|(Integer.toUnsignedLong(high)<<32);}

    /** Answer the fixed-size native corpus as independent strict Java CPU
     * arithmetic. NaNs are canonicalized only in the answer lanes. */
    public static byte[] answers(byte[] questions) {
        if(questions.length!=ASK_BYTES)throw new IllegalArgumentException("wrong numeric proof question length");
        var in=little(questions);var out=little(new byte[ANSWER_BYTES]);
        for(int i=0;i<COUNT;i++){
            long q0=in.getLong(),q1=in.getLong(),q2=in.getLong();
            double a=Double.longBitsToDouble(q0),b=Double.longBitsToDouble(q1),c=Double.longBitsToDouble(q2);
            float x=(float)a,y=(float)b,z=(float)c;
            out.putLong(wide(a*b+c));out.putLong(wide(a+b));out.putLong(wide(a/b));
            out.putLong(wide(Math.sqrt(a)));out.putLong(wide(Math.floor(a)));
            out.putLong(narrow(x)|(narrow(x*y+z)<<32));out.putLong(narrow(x/y)|(narrow(x-y)<<32));
            out.putLong(pair((int)Math.floor(a),(int)Math.floor((double)x)));
            long said=(a<b?1:0)|(a>b?2:0)|(a==b?4:0)|(a<=b?8:0)|(x<y?16:0)|(x>y?32:0)
                |(x==y?64:0)|(x>=y?128:0)|(Double.isNaN(a)?256:0)|(Float.isNaN(x)?512:0);
            out.putLong(said);
            int m=(int)q0,n=(int)((q1>>>40)&1023)+1,w=(int)(q2>>>20);
            out.putLong(pair(m%n,m/n));
            float left=((float)(w&0xfffff)*3439.0f+(float)(w>>>20)*147.0f)%13.0f;
            out.putLong(wide((double)m)^narrow(left));
            long s=q0^(q1*116129781L);
            s=s*s*42317861L+s*11L;
            out.putLong((s>>16)+Long.rotateLeft(q2,17));
        }
        return out.array();
    }

    /** Offline exact equality only. It is not a device or execution grant. */
    public static boolean agrees(byte[] asked,byte[] given) {
        return asked.length==ASK_BYTES&&given.length==ANSWER_BYTES&&Arrays.equals(answers(asked),given);
    }
}
