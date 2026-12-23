package calcite.game;

/** Vanilla's table atan2 used by azimuth and numerical replays. */
public final class TableAtan2 {
    private static final double FRAC_BIAS=0x1.0p44;
    private static final double[] ARC=new double[257],COS=new double[257];
    static {
        for(int i=0;i<ARC.length;i++)COS[i]=StrictMath.cos(ARC[i]=StrictMath.asin(i/256.0));
    }
    private TableAtan2(){}
    public static double angle(double y, double x) {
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

    public static double invSqrt(double x) {
        double guess = Double.longBitsToDouble(6910469410427058090L - (Double.doubleToRawLongBits(x) >> 1));
        return guess * (1.5 - .5 * x * guess * guess);
    }

}
