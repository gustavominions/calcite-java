package calcite.wire;

/** 26.4.1 LpVec3: mixed-endian 48-bit velocity with an optional VarInt scale continuation. */
public final class PackedVelocity {
    private static final double ZERO_THRESHOLD=3.051944088384301e-5;
    private static final double ABS_MAX=17179869183.0;
    private static final double AXIS_MAX=32766.0;
    private PackedVelocity() {}

    public record Vec(double x,double y,double z) {}
    public static byte[] encode(Vec v) { var w=new PacketWriter(11); write(w,v); return w.toByteArray(); }
    public static Vec decode(byte[] bytes) throws ProtocolException {
        var r=new PacketReader(bytes); var v=read(r); r.finish(); return v;
    }
    static void write(PacketWriter w,Vec v) {
        write(w,v.x(),v.y(),v.z());
    }
    static void write(PacketWriter w,double rawX,double rawY,double rawZ) {
        double x=clean(rawX), y=clean(rawY), z=clean(rawZ);
        double most=Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));
        if(most<ZERO_THRESHOLD) { w.u8(0); return; }
        long scale=(long)Math.ceil(most);
        boolean continuation=scale>3;
        long bits=(scale&3) | (continuation?4:0) | quantize(x/scale)<<3 | quantize(y/scale)<<18 | quantize(z/scale)<<33;
        w.u8((int)bits&255).u8((int)(bits>>>8)&255).i32((int)(bits>>>16));
        if(continuation) w.varInt((int)(scale>>>2));
    }
    static Vec read(PacketReader r) throws ProtocolException {
        int first=r.u8();
        if(first==0) return new Vec(0,0,0);
        int second=r.u8();
        long bits=Integer.toUnsignedLong(r.i32())<<16 | (long)second<<8 | first;
        long scale=first&3;
        if((first&4)!=0) {
            long hi=Integer.toUnsignedLong(r.varInt());
            if(hi==0) throw new ProtocolException("invalid packed-velocity scale continuation");
            scale|=hi<<2;
        }
        if(scale==0) throw new ProtocolException("nonzero packed velocity has zero scale");
        return new Vec(unpack(bits>>>3)*scale,unpack(bits>>>18)*scale,unpack(bits>>>33)*scale);
    }
    private static long quantize(double x) { return Math.round((x*.5+.5)*AXIS_MAX); }
    private static double unpack(long x) { return Math.min(x&32767,AXIS_MAX)*2.0/AXIS_MAX-1.0; }
    private static double clean(double x) { return Double.isNaN(x)?0:Math.clamp(x,-ABS_MAX,ABS_MAX); }
}
