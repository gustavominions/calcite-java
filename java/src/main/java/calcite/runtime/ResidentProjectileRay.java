package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.Vec3;
import java.util.UUID;

/** The first nearest entity face before the block (or miss) at the end of this ray. */
final class ResidentProjectileRay {
    private static final double EPS=1e-7;
    private final Vec3 from;
    private final double dx,dy,dz,margin;
    private double nearest=Double.MAX_VALUE;
    record Hit(int entity,UUID uuid,boolean player,Vec3 point){}
    private Hit hit;
    ResidentProjectileRay(Vec3 from,Vec3 to,int tick){
        this.from=from;dx=to.x()-from.x();dy=to.y()-from.y();dz=to.z()-from.z();margin=margin(tick);
    }
    static float margin(int tick){return Math.clamp((float)(tick-2)/20F,0F,.3F);}
    Hit hit(){return hit;}
    void consider(int entity,UUID uuid,boolean player,Aabb target){
        double x=from.x(),y=from.y(),z=from.z(),t=1;
        double x0=target.minX()-margin,y0=target.minY()-margin,z0=target.minZ()-margin,
                x1=target.maxX()+margin,y1=target.maxY()+margin,z1=target.maxZ()+margin;
        if(dx>EPS||dx<-EPS)t=face(t,dx,dy,dz,dx>0?x0:x1,y0,y1,z0,z1,x,y,z);
        if(dy>EPS||dy<-EPS)t=face(t,dy,dz,dx,dy>0?y0:y1,z0,z1,x0,x1,y,z,x);
        if(dz>EPS||dz<-EPS)t=face(t,dz,dx,dy,dz>0?z0:z1,x0,x1,y0,y1,z,x,y);
        if(t==1)return;
        double hx=x+t*dx,hy=y+t*dy,hz=z+t*dz;
        double rx=hx-x,ry=hy-y,rz=hz-z,d=rx*rx+ry*ry+rz*rz;
        if(d<nearest){nearest=d;hit=new Hit(entity,uuid,player,new Vec3(hx,hy,hz));}
    }
    private static double face(double limit,double da,double db,double dc,double edge,double b0,double b1,
            double c0,double c1,double a,double b,double c){
        double t=(edge-a)/da,atB=b+t*db,atC=c+t*dc;
        return t>0&&t<limit&&b0-EPS<atB&&atB<b1+EPS&&c0-EPS<atC&&atC<c1+EPS?t:limit;
    }
}
