package calcite.command;

// LocalCoordinates.apply from MIT Calcite command/coordinates.calx and math/mth.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.Vec3;

/** 26.4 source-local XYZ position transform, in native evaluation order. */
public final class CommandLocalCoordinates {
    private CommandLocalCoordinates() {}
    private static final double SCALE=10430.378350470453;
    private static final float RAD=0.017453292f;
    private static float at(long step){
        if(step==0||step==32768)return 0f;
        if(step==16384)return 1f;
        if(step==49152)return -1f;
        return (float)StrictMath.sin(step/SCALE);
    }
    private static float sin(double angle){
        return angle>=0?at((long)(angle*SCALE+.5)&65535):-at((long)(-angle*SCALE+.5)&65535);
    }
    private static float cos(double angle){return at((long)(Math.abs(angle)*SCALE+16384+.5)&65535);}

    public static Vec3 position(Vec3 source,float pitch,float yaw,double left,double up,double forward) {
        if(!Float.isFinite(pitch)||!Float.isFinite(yaw)||!Double.isFinite(left)
                ||!Double.isFinite(up)||!Double.isFinite(forward))throw new IllegalArgumentException("invalid local coordinate");
        float yc=cos((yaw+90f)*RAD),ys=sin((yaw+90f)*RAD);
        float xc=cos(-pitch*RAD),xs=sin(-pitch*RAD);
        float uc=cos((-pitch+90f)*RAD),us=sin((-pitch+90f)*RAD);
        double fx=yc*xc,fy=xs,fz=ys*xc;
        double ux=yc*uc,uy=us,uz=ys*uc;
        double lx=-(fy*uz-fz*uy),ly=-(fz*ux-fx*uz),lz=-(fx*uy-fy*ux);
        return new Vec3(source.x()+(fx*forward+ux*up+lx*left),
                source.y()+(fy*forward+uy*up+ly*left),source.z()+(fz*forward+uz*up+lz*left));
    }
}
