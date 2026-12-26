package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import java.util.function.ToIntFunction;

/** Native six wool-occlusion rays for the bounded actual berry source slice.
 * Cell callback: -1 unknown, 0 clear, 1 tagged occluder. No generic ray owner. */
final class LiveBerryOcclusion {
    private static final double NUDGE=(double)1.0e-5f;
    private static final int[][] WAYS={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private LiveBerryOcclusion(){}
    static Vec3 origin(BlockPos p,int way){var d=WAYS[way];return new Vec3(p.x()+.5+d[0]*NUDGE,p.y()+.5+d[1]*NUDGE,p.z()+.5+d[2]*NUDGE);}
    static Vec3 center(BlockPos p){return new Vec3(p.x()+.5,p.y()+.5,p.z()+.5);}
    static int allSix(BlockPos from,BlockPos to,ToIntFunction<BlockPos> cell){
        var end=center(to);
        for(int way=0;way<6;way++){
            int hit=line(origin(from,way),end,cell);
            if(hit!=1)return hit;
        }
        return 1;
    }
    private static int sign(double delta){return delta==0?0:delta>0?1:-1;}
    private static double frac(double value){return value-Math.floor(value);}
    /** Exact native line_blocks/line_hits_fast steps and strict tie ordering. */
    static int line(Vec3 from,Vec3 to,ToIntFunction<BlockPos> cell){
        double fx=from.x(),fy=from.y(),fz=from.z(),tx=to.x(),ty=to.y(),tz=to.z();
        if(fx==tx&&fy==ty&&fz==tz)return 0;
        double toX=tx+-1.0e-7*(fx-tx),toY=ty+-1.0e-7*(fy-ty),toZ=tz+-1.0e-7*(fz-tz);
        double fromX=fx+-1.0e-7*(tx-fx),fromY=fy+-1.0e-7*(ty-fy),fromZ=fz+-1.0e-7*(tz-fz);
        int bx=(int)Math.floor(fromX),by=(int)Math.floor(fromY),bz=(int)Math.floor(fromZ);
        int hit=cell.applyAsInt(new BlockPos(bx,by,bz));if(hit!=0)return hit;
        double dx=toX-fromX,dy=toY-fromY,dz=toZ-fromZ;
        int sx=sign(dx),sy=sign(dy),sz=sign(dz);
        double deltaX=sx==0?Double.MAX_VALUE:(double)sx/dx,
                deltaY=sy==0?Double.MAX_VALUE:(double)sy/dy,deltaZ=sz==0?Double.MAX_VALUE:(double)sz/dz;
        double tX=deltaX*(sx>0?1.0-frac(fromX):frac(fromX)),
               tY=deltaY*(sy>0?1.0-frac(fromY):frac(fromY)),tZ=deltaZ*(sz>0?1.0-frac(fromZ):frac(fromZ));
        while(tX<=1||tY<=1||tZ<=1){
            if(tX<tY){
                if(tX<tZ){bx+=sx;tX+=deltaX;}
                else{bz+=sz;tZ+=deltaZ;}
            }else if(tY<tZ){by+=sy;tY+=deltaY;}
            else{bz+=sz;tZ+=deltaZ;}
            hit=cell.applyAsInt(new BlockPos(bx,by,bz));if(hit!=0)return hit;
        }
        return 0;
    }
}
