package calcite.runtime;

import calcite.game.*;
import java.util.HashSet;

/** Fluid contact on the actual axis-ordered pieces of an accepted resident move. */
final class ResidentFallContact {
    private static final double INNER=(double)1.0e-5F, FACE=1.0e-7;
    private ResidentFallContact(){}
    static BodyKinematics.Fall after(FluidCurrents.Blocks cells,Aabb body,Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand){
        var before=FluidCurrents.at(cells,body,true,null);
        boolean wet=before.waterDepth()>0 || touchesWater(cells,body,ask,moved);
        return BodyKinematics.fall(prior,moved.y(),wet,before.lavaDepth()>0,resetsOnLand);
    }
    static boolean touchesWater(FluidCurrents.Blocks cells,Aabb body,Vec3 ask,Vec3 moved){
        var sweep=body.sweep(moved.x(),moved.y(),moved.z());
        boolean possible=false;
        for(int x=floor(sweep.minX())>>4;x<=(floor(sweep.maxX())>>4)&&!possible;x++)
            for(int z=floor(sweep.minZ())>>4;z<=(floor(sweep.maxZ())>>4)&&!possible;z++)
                possible=cells.hasFluidSections(x,z,floor(sweep.minY()),floor(sweep.maxY()));
        if(!possible)return false;
        var walk=new Walk(cells);
        if(moved.y()==0&&moved.x()==0&&moved.z()==0)return walk.leg(body,1,0);
        boolean zFirst=Math.abs(ask.x())<Math.abs(ask.z());
        for(int i=0;i<3;i++){
            int axis=i==0?1:(i==1)==zFirst?2:0;
            double step=axis==0?moved.x():axis==1?moved.y():moved.z();
            if(step==0)continue;
            if(walk.left>0&&walk.leg(body,axis,step))return true;
            body=shift(body,axis,step);
        }
        return walk.left<=0&&walk.leg(body,1,0);
    }
    private static final class Walk {
        final FluidCurrents.Blocks cells;
        final HashSet<BlockPos> visited=new HashSet<>();
        int left=16;
        Walk(FluidCurrents.Blocks cells){this.cells=cells;}
        boolean leg(Aabb start,int axis,double delta){
            var end=shift(start,axis,delta).deflate(INNER);
            if(delta*delta<(double)(1.0e-5F*1.0e-5F)){
                left--;
                return group(start,axis,delta,end,null);
            }
            var back=shift(end,axis,-delta);
            var seen=new HashSet<BlockPos>();
            if(group(start,axis,delta,back,seen))return true;
            // In an axial stretch the native furthest corner is always high x, low y, high z.
            int sign=delta>0?1:-1;
            int kx=axis==0?1:-1,ky=axis==2?-sign:-1,kz=axis==0?-sign:axis==1?sign:1;
            var center=end.center();
            double sx=end.maxX()-end.minX(),sy=end.maxY()-end.minY(),sz=end.maxZ()-end.minZ();
            var edge=new Vec3(center.x()+sx*.5*kx,center.y()+sy*.5*ky,center.z()+sz*.5*kz);
            double corner=axis==0?edge.x():axis==1?edge.y():edge.z();
            double from=corner-delta;
            int direction=delta>0?1:-1,cell=floor(from),steps=0,last=0;
            while(true){
                cell+=direction;
                double face=direction>0?cell:cell+1.0;
                double t=(face-from)/delta;
                if(t>=1)break;
                if(t<=0)continue;
                if(++steps>=left){left-=last+1;return false;}
                int x=axis==0?cell:floor(edge.x()),y=axis==1?cell:floor(edge.y()),z=axis==2?cell:floor(edge.z());
                int ox=floor(nudge(axis==0?face:edge.x(),x)-sx*kx);
                int oy=floor(nudge(axis==1?face:edge.y(),y)-sy*ky);
                int oz=floor(nudge(axis==2?face:edge.z(),z)-sz*kz);
                int before=seen.size();
                if(group(start,axis,delta,new Aabb(x,y,z,ox,oy,oz),seen))return true;
                if(seen.size()!=before)last=steps;
            }
            if(steps+1<left){
                int before=seen.size();
                if(group(start,axis,delta,end,seen))return true;
                if(seen.size()!=before)last=steps+1;
            }
            left-=last+1;
            return false;
        }
        boolean group(Aabb body,int axis,double delta,Aabb candidates,HashSet<BlockPos> seen){
            int lx=floor(candidates.minX()),ly=floor(candidates.minY()),lz=floor(candidates.minZ());
            int nx=floor(candidates.maxX())-lx,ny=floor(candidates.maxY())-ly,nz=floor(candidates.maxZ())-lz;
            // A stationary segment uses BlockPos.betweenClosed order. The moving iterator
            // instead uses corners_toward: y outside, the major horizontal axis in the
            // middle, advancing each coordinate in its signed direction of travel.
            if(seen==null){
                for(int iz=0;iz<=nz;iz++)for(int iy=0;iy<=ny;iy++)for(int ix=0;ix<=nx;ix++)
                    if(cell(body,axis,delta,lx+ix,ly+iy,lz+iz,null))return true;
            }else{
                int wx=axis==0&&delta<0?-1:1,wy=axis==1&&delta<0?-1:1,wz=axis==2&&delta<0?-1:1;
                int sx=wx<0?lx+nx:lx,sy=wy<0?ly+ny:ly,sz=wz<0?lz+nz:lz;
                boolean zMajor=axis==2;
                int outer=zMajor?nz:nx,inner=zMajor?nx:nz;
                for(int iy=0;iy<=ny;iy++)for(int a=0;a<=outer;a++)for(int b=0;b<=inner;b++)
                    if(cell(body,axis,delta,sx+(zMajor?b:a)*wx,sy+iy*wy,sz+(zMajor?a:b)*wz,seen))return true;
            }
            return false;
        }
        boolean cell(Aabb body,int axis,double delta,int x,int y,int z,HashSet<BlockPos> seen){
            var p=new BlockPos(x,y,z);
            if(seen!=null&&!seen.add(p))return false;
            var fluid=cells.fluid(cells.state(p));
            if(!cells.water(fluid.id())||!visited.add(p))return false;
            double top=FluidCurrents.height(cells,p,fluid);
            return crosses(body,axis,delta,new Aabb(x,y,z,x+1.0,y+top,z+1.0));
        }
    }
    private static boolean crosses(Aabb body,int axis,double delta,Aabb fluid){
        var grown=fluid.inflate((body.maxX()-body.minX())*.5-FACE,(body.maxY()-body.minY())*.5-FACE,
                (body.maxZ()-body.minZ())*.5-FACE);
        var from=body.center();
        var to=new Vec3(from.x()+(axis==0?delta:0),from.y()+(axis==1?delta:0),from.z()+(axis==2?delta:0));
        if(grown.contains(from)||grown.contains(to))return true;
        if(Math.abs(delta)<=FACE)return false;
        double a=axis==0?from.x():axis==1?from.y():from.z();
        double t=((delta>0?grown.lo(axis):grown.hi(axis))-a)/delta;
        if(!(t>0&&t<1))return false;
        for(int k=0;k<3;k++)if(k!=axis){
            double v=k==0?from.x():k==1?from.y():from.z();
            if(!(v>grown.lo(k)-FACE&&v<grown.hi(k)+FACE))return false;
        }
        return true;
    }
    private static Aabb shift(Aabb b,int axis,double d){return b.move(axis==0?d:0,axis==1?d:0,axis==2?d:0);}
    private static double nudge(double at,int cell){return Math.max((float)cell+1.0e-5F,Math.min(at,cell+1.0-INNER));}
    private static int floor(double x){return (int)Math.floor(x);}
}
