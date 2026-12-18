package calcite.oracle;

import java.nio.ByteBuffer;
import java.util.List;

/** Java port of the pinned Calx numerical rig probes, not a Minecraft server integration test. */
final class MathProbes {
    private static final double SIN_SCALE = 10430.378350470453;
    private static final double FRAC_BIAS = 0x1.0p44;
    private static final float[] SINE = new float[65536];
    private static final double[] ARC = new double[257];
    private static final double[] COS = new double[257];
    static {
        for (int i = 0; i < SINE.length; i++) SINE[i] = (float)StrictMath.sin(i / SIN_SCALE);
        SINE[0] = 0; SINE[16384] = 1; SINE[32768] = 0; SINE[49152] = -1;
        for (int i = 0; i < ARC.length; i++) COS[i] = StrictMath.cos(ARC[i] = StrictMath.asin(i / 256.0));
    }
    private MathProbes() {}

    private enum Function { SIN, COS, TAN, ASIN, ACOS, ATAN, EXP, LOG, LOG10, LOG1P, EXPM1, SQRT, CBRT, SINH, COSH, TANH, ATAN2, POW, HYPOT }

    static byte[] unaryOrBinary(String name, List<byte[]> blobs, boolean intrinsic) {
        var fn = switch (name) {
            case "sin" -> Function.SIN;
            case "cos" -> Function.COS;
            case "tan" -> Function.TAN;
            case "asin" -> Function.ASIN;
            case "acos" -> Function.ACOS;
            case "atan" -> Function.ATAN;
            case "exp" -> Function.EXP;
            case "log" -> Function.LOG;
            case "log10" -> Function.LOG10;
            case "log1p" -> Function.LOG1P;
            case "expm1" -> Function.EXPM1;
            case "sqrt" -> Function.SQRT;
            case "cbrt" -> Function.CBRT;
            case "sinh" -> Function.SINH;
            case "cosh" -> Function.COSH;
            case "tanh" -> Function.TANH;
            case "atan2" -> Function.ATAN2;
            case "pow" -> Function.POW;
            case "hypot" -> Function.HYPOT;
            default -> throw new IllegalArgumentException("unknown math function " + name);
        };
        boolean two = fn == Function.ATAN2 || fn == Function.POW || fn == Function.HYPOT;
        var in = input(blobs, two ? 16 : 8);
        // Each unary value is replaced after being read; the adapter owns both buffers.
        var out = two ? ByteBuffer.allocate(in.remaining() / 2) : ByteBuffer.wrap(in.array());
        while (in.hasRemaining()) {
            double a = in.getDouble(), b = two ? in.getDouble() : 0;
            double v = switch (fn) {
                case SIN -> intrinsic ? Math.sin(a) : StrictMath.sin(a);
                case COS -> intrinsic ? Math.cos(a) : StrictMath.cos(a);
                case TAN -> intrinsic ? Math.tan(a) : StrictMath.tan(a);
                case ASIN -> intrinsic ? Math.asin(a) : StrictMath.asin(a);
                case ACOS -> intrinsic ? Math.acos(a) : StrictMath.acos(a);
                case ATAN -> intrinsic ? Math.atan(a) : StrictMath.atan(a);
                case EXP -> intrinsic ? Math.exp(a) : StrictMath.exp(a);
                case LOG -> intrinsic ? Math.log(a) : StrictMath.log(a);
                case LOG10 -> intrinsic ? Math.log10(a) : StrictMath.log10(a);
                case LOG1P -> intrinsic ? Math.log1p(a) : StrictMath.log1p(a);
                case EXPM1 -> intrinsic ? Math.expm1(a) : StrictMath.expm1(a);
                case SQRT -> intrinsic ? Math.sqrt(a) : StrictMath.sqrt(a);
                case CBRT -> intrinsic ? Math.cbrt(a) : StrictMath.cbrt(a);
                case SINH -> intrinsic ? Math.sinh(a) : StrictMath.sinh(a);
                case COSH -> intrinsic ? Math.cosh(a) : StrictMath.cosh(a);
                case TANH -> intrinsic ? Math.tanh(a) : StrictMath.tanh(a);
                case ATAN2 -> intrinsic ? Math.atan2(a, b) : StrictMath.atan2(a, b);
                case POW -> intrinsic ? Math.pow(a, b) : StrictMath.pow(a, b);
                case HYPOT -> intrinsic ? Math.hypot(a, b) : StrictMath.hypot(a, b);
            };
            out.putLong(Double.doubleToLongBits(v));
        }
        return out.array();
    }

    static byte[] mth(String name, List<byte[]> blobs) {
        if (name.equals("sin_table")) {
            if (!blobs.isEmpty()) throw new IllegalArgumentException("sin_table takes no blobs");
            var out = ByteBuffer.allocate(SINE.length * 4);
            for (float v : SINE) out.putInt(Float.floatToIntBits(v));
            return out.array();
        }
        int src = switch (name) {
            case "sin", "cos", "floor", "fast_inv_sqrt" -> 8;
            case "atan2" -> 16;
            case "wrap_degrees" -> 4;
            case "get_seed" -> 12;
            default -> throw new IllegalArgumentException("unknown Mth function " + name);
        };
        int dst = switch (name) {
            case "atan2", "fast_inv_sqrt", "get_seed" -> 8;
            default -> 4;
        };
        var in = input(blobs, src);
        var out = ByteBuffer.allocate(in.remaining() / src * dst);
        while (in.hasRemaining()) {
            switch (name) {
                case "sin" -> {
                    double a = in.getDouble();
                    float v = a >= 0 ? SINE[(int)((long)(a * SIN_SCALE + .5) & 65535)]
                            : -SINE[(int)((long)(-a * SIN_SCALE + .5) & 65535)];
                    out.putInt(Float.floatToIntBits(v));
                }
                case "cos" -> {
                    double a = in.getDouble(), abs = a >= 0 ? a : -a;
                    out.putInt(Float.floatToIntBits(SINE[(int)((long)(abs * SIN_SCALE + 16384 + .5) & 65535)]));
                }
                case "floor" -> {
                    double a = in.getDouble();
                    out.putInt((int)StrictMath.floor(a));
                }
                case "fast_inv_sqrt" -> out.putLong(Double.doubleToLongBits(invSqrt(in.getDouble())));
                case "atan2" -> out.putLong(Double.doubleToLongBits(atan2(in.getDouble(), in.getDouble())));
                case "wrap_degrees" -> {
                    float a = in.getFloat() % 360f;
                    if (a >= 180f) a -= 360f;
                    if (a < -180f) a += 360f;
                    out.putInt(Float.floatToIntBits(a));
                }
                case "get_seed" -> out.putLong(positionSeed(in.getInt(), in.getInt(), in.getInt()));
                default -> throw new AssertionError();
            }
        }
        return out.array();
    }

    static long positionSeed(int x, int y, int z) {
        long t = (long)(x * 3129871) ^ ((long)z * 116129781L) ^ y;
        return (t * t * 42317861L + t * 11L) >> 16;
    }

    private static double atan2(double y, double x) {
        double d2 = x*x + y*y;
        if (Double.isNaN(d2)) return Double.NaN;
        boolean negY = y < 0, negX = x < 0;
        if (negY) y = -y;
        if (negX) x = -x;
        boolean steep = y > x;
        if (steep) { double t = x; x = y; y = t; }
        double inv = invSqrt(d2);
        x *= inv; y *= inv;
        double yp = FRAC_BIAS + y;
        int i = (int)Double.doubleToRawLongBits(yp);
        double s = yp - FRAC_BIAS;
        double d = y * COS[i] - x * s;
        double theta = ARC[i] + (6 + d*d)*d*(1.0/6.0);
        if (steep) theta = StrictMath.PI / 2 - theta;
        if (negX) theta = StrictMath.PI - theta;
        return negY ? -theta : theta;
    }

    private static double invSqrt(double x) {
        double guess = Double.longBitsToDouble(6910469410427058090L - (Double.doubleToRawLongBits(x) >> 1));
        return guess * (1.5 - .5 * x * guess * guess);
    }

    private static ByteBuffer input(List<byte[]> blobs, int size) {
        if (blobs.size() != 1 || blobs.getFirst().length % size != 0)
            throw new IllegalArgumentException("expected one blob of whole " + size + "-byte records");
        return ByteBuffer.wrap(blobs.getFirst());
    }
}
