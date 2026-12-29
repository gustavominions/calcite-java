package calcite.game;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Pure stock geometry from world/inside.calx: intersected, swept_boxes and
 * the leading-corner grid walk. No block query, ticket, effect or runtime
 * admission is performed. Bounded offline inputs retain the native order.
 */
public final class InsideTraversal {
    private static final double INNER=(double)1.0e-5F, EPS=1.0e-7;
    private static final double STILL=(double)(1.0e-5F*1.0e-5F);
    private static final int MAX_CELLS=262144, MAX_TOTAL=1048576;
    private InsideTraversal(){}

    /** Closed block coordinates; public results always have sorted bounds. */
    public record SweptBox(int x0,int y0,int z0,int x1,int y1,int z1) {
        public boolean holds(BlockPos p){
            return p.x()>=x0&&p.x()<=x1&&p.y()>=y0&&p.y()<=y1&&p.z()>=z0&&p.z()<=z1;
        }
        SweptBox sorted(){return new SweptBox(Math.min(x0,x1),Math.min(y0,y1),Math.min(z0,z1),
                Math.max(x0,x1),Math.max(y0,y1),Math.max(z0,z1));}
        int count(){
            long nx=(long)x1-x0+1,ny=(long)y1-y0+1,nz=(long)z1-z0+1;
            if(nx<1||ny<1||nz<1||nx>MAX_CELLS||ny>MAX_CELLS||nz>MAX_CELLS||nx*ny*nz>MAX_CELLS)
                throw new IllegalArgumentException("inside box exceeds offline geometry budget");
            return (int)(nx*ny*nz);
        }
    }
    public record Met(BlockPos position,int step,int group){}
    public record Walked(List<Met> met,List<BlockPos> ends){
        public Walked{met=List.copyOf(met);ends=List.copyOf(ends);}
    }

    /** Native BlockGetter.forEachBlockIntersectedBetween for one direct move.
     * The target is already the final (possibly caller-deflated) box. */
    public static Walked intersected(Vec3 from,Vec3 to,Aabb target){
        Vec3 d=checked(from,to,target);
        var met=new ArrayList<Met>();var ends=new ArrayList<BlockPos>();
        var end=blocksOf(target);
        if(lengthSquared(d)<STILL){
            end.count();
            for(int z=end.z0;z<=end.z1;z++)for(int y=end.y0;y<=end.y1;y++)for(int x=end.x0;x<=end.x1;x++)
                met.add(new Met(new BlockPos(x,y,z),0,0));
            ends.add(new BlockPos(end.x1,end.y1,end.z1));
        }else{
            var start=blocksOf(target.move(-d.x(),-d.y(),-d.z()));
            var travel=travelBoxes(d,target);
            long total=(long)start.count()+end.count();
            for(var b:travel)total+=b.sorted().count();
            if(total>MAX_TOTAL)throw new IllegalArgumentException("inside sweep budget");
            var visited=new HashSet<Long>();
            addGroup(start,d,0,true,visited,met,ends);
            for(int i=0;i<travel.size();i++)
                addGroup(travel.get(i),d,i+1,false,visited,met,ends);
            addGroup(end,d,travel.size()+1,false,visited,met,ends);
        }
        return new Walked(met,ends);
    }

    /** Native swept_boxes: the overlapping closed boxes along the same
     * line, including beginning/final boxes even when they coincide. */
    public static List<SweptBox> sweptBoxes(Vec3 from,Vec3 to,Aabb target){
        Vec3 d=checked(from,to,target);var out=new ArrayList<SweptBox>();
        if(!(lengthSquared(d)<STILL)){
            out.add(blocksOf(target.move(-d.x(),-d.y(),-d.z())));
            out.addAll(travelBoxes(d,target));
        }
        out.add(blocksOf(target));
        var sorted=out.stream().map(SweptBox::sorted).toList();
        long total=0;
        for(var b:sorted){total+=b.count();if(total>MAX_TOTAL)throw new IllegalArgumentException("inside sweep budget");}
        return sorted;
    }
    private static Vec3 checked(Vec3 from,Vec3 to,Aabb target){
        Objects.requireNonNull(from);Objects.requireNonNull(to);Objects.requireNonNull(target);
        double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        for(double v:new double[]{from.x(),from.y(),from.z(),to.x(),to.y(),to.z(),
                target.minX(),target.minY(),target.minZ(),target.maxX(),target.maxY(),target.maxZ()})
            if(!Double.isFinite(v)||Math.abs(v)>30_000_128.0)throw new IllegalArgumentException("outside bounded stock geometry");
        for(double v:new double[]{dx,dy,dz,target.maxX()-target.minX(),target.maxY()-target.minY(),target.maxZ()-target.minZ()})
            if(!Double.isFinite(v)||Math.abs(v)>64.0)throw new IllegalArgumentException("inside step exceeds offline geometry budget");
        return new Vec3(dx,dy,dz);
    }
    private static double lengthSquared(Vec3 v){return v.x()*v.x()+v.y()*v.y()+v.z()*v.z();}
    private static SweptBox blocksOf(Aabb a){return new SweptBox(floor(a.minX()),floor(a.minY()),floor(a.minZ()),floor(a.maxX()),floor(a.maxY()),floor(a.maxZ()));}
    private static int floor(double v){return (int)Math.floor(v);}
    private static double frac(double v){return v-Math.floor(v);}
    private static int sign(double v){return v==0.0?0:v>0.0?1:-1;}
    private static double clamp(double v,double lo,double hi){return v<lo?lo:v>hi?hi:v;}
    private static double nudge(double v,int b){return clamp(v,(double)((float)b+1.0e-5F),(double)b+1.0-INNER);}

    private static void addGroup(SweptBox b,Vec3 d,int step,boolean first,HashSet<Long> visited,List<Met> met,List<BlockPos> ends){
        int group=ends.size();
        if((long)met.size()+b.sorted().count()>MAX_TOTAL)throw new IllegalArgumentException("inside sweep budget");
        var last=cornersToward(b,d,p->{
            boolean added=visited.add(p.pack());
            if(first||added)met.add(new Met(p,step,group));
        });
        ends.add(last);
    }
    // Native betweenCornersInDirection: signed Y outermost, then the
    // greater requested horizontal axis first; X wins the exact tie.
    private static BlockPos cornersToward(SweptBox raw,Vec3 d,Consumer<BlockPos> visit){
        var b=raw.sorted();b.count();
        int sx=d.x()>=0?b.x0:b.x1,sy=d.y()>=0?b.y0:b.y1,sz=d.z()>=0?b.z0:b.z1;
        int wx=d.x()>=0?1:-1,wy=d.y()>=0?1:-1,wz=d.z()>=0?1:-1;
        int nx=b.x1-b.x0,ny=b.y1-b.y0,nz=b.z1-b.z0;
        if(Math.abs(d.x())<Math.abs(d.z())){
            for(int iy=0;iy<=ny;iy++)for(int iz=0;iz<=nz;iz++)for(int ix=0;ix<=nx;ix++)
                visit.accept(new BlockPos(sx+ix*wx,sy+iy*wy,sz+iz*wz));
        }else{
            for(int iy=0;iy<=ny;iy++)for(int ix=0;ix<=nx;ix++)for(int iz=0;iz<=nz;iz++)
                visit.accept(new BlockPos(sx+ix*wx,sy+iy*wy,sz+iz*wz));
        }
        return new BlockPos(sx+nx*wx,sy+ny*wy,sz+nz*wz);
    }
    private static BlockPos furthestCorner(Vec3 d){
        double ax=Math.abs(d.x()),ay=Math.abs(d.y()),az=Math.abs(d.z());
        int xs=d.x()>=0?1:-1,ys=d.y()>=0?1:-1,zs=d.z()>=0?1:-1;
        if(ax<=ay&&ax<=az)return new BlockPos(-xs,-zs,ys);
        if(ay<=az)return new BlockPos(zs,-ys,-xs);
        return new BlockPos(-ys,xs,-zs);
    }

    private static List<SweptBox> travelBoxes(Vec3 d,Aabb target){
        var out=new ArrayList<SweptBox>();
        double dx=d.x(),dy=d.y(),dz=d.z();
        double sx=target.maxX()-target.minX(),sy=target.maxY()-target.minY(),sz=target.maxZ()-target.minZ();
        Vec3 c=target.center();BlockPos k=furthestCorner(d);
        Vec3 to=new Vec3(c.x()+sx*.5*k.x(),c.y()+sy*.5*k.y(),c.z()+sz*.5*k.z());
        Vec3 from=new Vec3(to.x()-dx,to.y()-dy,to.z()-dz);
        int bx=floor(from.x()),by=floor(from.y()),bz=floor(from.z());
        int gx=sign(dx),gy=sign(dy),gz=sign(dz);
        double deltaX=gx==0?Double.MAX_VALUE:(double)gx/dx;
        double deltaY=gy==0?Double.MAX_VALUE:(double)gy/dy;
        double deltaZ=gz==0?Double.MAX_VALUE:(double)gz/dz;
        double tx=deltaX*(gx>0?1.0-frac(from.x()):frac(from.x()));
        double ty=deltaY*(gy>0?1.0-frac(from.y()):frac(from.y()));
        double tz=deltaZ*(gz>0?1.0-frac(from.z()):frac(from.z()));
        int visits=0;
        while(tx<=1.0||ty<=1.0||tz<=1.0){
            if(++visits>256)throw new IllegalArgumentException("inside corner DDA exceeds offline budget");
            // Strict comparisons preserve native Z then Y then X ties.
            if(tx<ty){
                if(tx<tz){bx+=gx;tx+=deltaX;}else{bz+=gz;tz+=deltaZ;}
            }else if(ty<tz){by+=gy;ty+=deltaY;}else{bz+=gz;tz+=deltaZ;}
            Vec3 hit=boxClip(new Aabb(bx,by,bz,bx+1,by+1,bz+1),from,to);
            if(hit==null)continue;
            int ox=floor(nudge(hit.x(),bx)-sx*k.x()),oy=floor(nudge(hit.y(),by)-sy*k.y()),oz=floor(nudge(hit.z(),bz)-sz*k.z());
            out.add(new SweptBox(bx,by,bz,ox,oy,oz));
        }
        return out;
    }

    private static Vec3 boxClip(Aabb b,Vec3 from,Vec3 to){
        return boxClip(b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ(),from,to);
    }
    // Raw extents are intentional: native swept_into inflates even a
    // degenerate body without re-sorting the resulting bounds.
    static Vec3 boxClip(double x0,double y0,double z0,double x1,double y1,double z1,Vec3 from,Vec3 to){
        double fx=from.x(),fy=from.y(),fz=from.z(),dx=to.x()-fx,dy=to.y()-fy,dz=to.z()-fz;
        double scale=1.0;
        if(dx>EPS)scale=clipPoint(scale,dx,dy,dz,x0,y0,y1,z0,z1,fx,fy,fz);
        else if(dx<-EPS)scale=clipPoint(scale,dx,dy,dz,x1,y0,y1,z0,z1,fx,fy,fz);
        if(dy>EPS)scale=clipPoint(scale,dy,dz,dx,y0,z0,z1,x0,x1,fy,fz,fx);
        else if(dy<-EPS)scale=clipPoint(scale,dy,dz,dx,y1,z0,z1,x0,x1,fy,fz,fx);
        if(dz>EPS)scale=clipPoint(scale,dz,dx,dy,z0,x0,x1,y0,y1,fz,fx,fy);
        else if(dz<-EPS)scale=clipPoint(scale,dz,dx,dy,z1,x0,x1,y0,y1,fz,fx,fy);
        return scale<1.0?new Vec3(fx+scale*dx,fy+scale*dy,fz+scale*dz):null;
    }
    private static double clipPoint(double scale,double da,double db,double dc,double point,
            double minB,double maxB,double minC,double maxC,double fromA,double fromB,double fromC){
        double t=(point-fromA)/da,pb=fromB+t*db,pc=fromC+t*dc;
        return 0.0<t&&t<scale&&minB-EPS<pb&&pb<maxB+EPS&&minC-EPS<pc&&pc<maxC+EPS?t:scale;
    }
}
