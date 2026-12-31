package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The scalar terrain adjustment for rigid structure boxes and jigsaw junctions. */
final class StructureBeardifier implements NoiseTerrain.DensityAdjustment {
    static final int BURY=1,THIN=2,BEARD_BOX=3,ENCAPSULATE=4;
    private static final int RADIUS=12,SIDE=RADIUS*2,CELLS=SIDE*SIDE*SIDE;
    private static final float[] KERNEL=kernel();
    record Rigid(StructureStarts.Box box,int adjustment,int groundDelta) {}
    record Point(int x,int groundY,int z) {}
    /** Exact ordered density inputs, not a spatial approximation or a hash. */
    record Input(List<Rigid> rigids,List<Point> junctions){
        Input{rigids=List.copyOf(rigids);junctions=List.copyOf(junctions);}
        boolean adapted(){return !rigids.isEmpty()||!junctions.isEmpty();}
    }
    Input input(){return new Input(rigids,junctions);}
    private final List<Rigid> rigids;
    private final List<Point> junctions;
    private final StructureStarts.Box affected;

    StructureBeardifier(List<Rigid> pieces,List<Point> junctions) {
        rigids=List.copyOf(pieces); this.junctions=List.copyOf(junctions);
        StructureStarts.Box box=null;
        // Native Gathered.finish bounds the support of each actual kernel,
        // including ground_level_delta (which may be outside the piece).
        for(var piece:pieces){
            int adjust=piece.adjustment;
            if(adjust<BURY||adjust>ENCAPSULATE)continue;
            var b=piece.box;
            int ground=b.minY()+piece.groundDelta,radius=adjust==BURY?5:11;
            int low=switch(adjust){
                case BURY,BEARD_BOX -> ground-11;
                case THIN -> ground-12;
                default -> b.minY()-11;
            };
            int high=switch(adjust){
                case BURY,THIN -> ground+11;
                default -> b.maxY()+11;
            };
            if(low<=high)box=enclose(box,new StructureStarts.Box(b.minX()-radius,low,b.minZ()-radius,
                    b.maxX()+radius,high,b.maxZ()+radius));
        }
        for(var j:junctions)box=enclose(box,new StructureStarts.Box(j.x-12,j.groundY-12,j.z-12,
                j.x+11,j.groundY+11,j.z+11));
        affected=box;
    }

    StructureStarts.Box affected() { return affected; }

    static StructureStarts.Box enclose(StructureStarts.Box a,StructureStarts.Box b) {
        return a==null?b:new StructureStarts.Box(Math.min(a.minX(),b.minX()),Math.min(a.minY(),b.minY()),Math.min(a.minZ(),b.minZ()),
                Math.max(a.maxX(),b.maxX()),Math.max(a.maxY(),b.maxY()),Math.max(a.maxZ(),b.maxZ()));
    }

    float value(int x,int y,int z) {
        var a=affected;
        if(a==null||x<a.minX()||x>a.maxX()||y<a.minY()||y>a.maxY()||z<a.minZ()||z>a.maxZ()) return 0f;
        float output=0f;
        for(var rigid:rigids) {
            var b=rigid.box;
            int dx=gap(x,b.minX(),b.maxX()),dz=gap(z,b.minZ(),b.maxZ());
            int ground=b.minY()+rigid.groundDelta,rel=y-ground;
            int dy=switch(rigid.adjustment) {
                case BURY,THIN -> rel;
                case BEARD_BOX -> gap(y,ground,b.maxY());
                case ENCAPSULATE -> gap(y,b.minY(),b.maxY());
                default -> 0;
            };
            output+=switch(rigid.adjustment) {
                case BURY -> bury(dx,dy/2f,dz);
                case THIN,BEARD_BOX -> beard(dx,dy,dz,rel)*.8f;
                case ENCAPSULATE -> bury(dx/2f,dy/2f,dz/2f)*.8f;
                default -> 0f;
            };
        }
        for(var point:junctions) {
            int dy=y-point.groundY;
            output+=beard(x-point.x,dy,z-point.z,dy)*.4f;
        }
        return output;
    }

    @Override public float sample(int x,int y,int z){return value(x,y,z);}

    /** Native Beardifier.add_to: clip a volume and its column supports,
     * accumulate rigid pieces followed by junctions into a private f32
     * column, then add that completed contribution once to the density
     * root. Java's volume ordering is y-fastest, then z, then x. */
    private record Span(Rigid rigid,Point joint,int x0,int x1,int y0,int y1,int z0,int z1){}
    private static int first(int bound,int origin,int step,int count){
        return (int)Math.max(0L,Math.min(count,-Math.floorDiv((long)origin-bound,step)));
    }
    private static int last(int bound,int origin,int step,int count){
        return (int)Math.max(-1L,Math.min(count-1L,Math.floorDiv((long)bound-origin,step)));
    }
    private static long end(int origin,int step,int count){return (long)origin+(long)(count-1)*step;}
    private static void span(List<Span> spans,Rigid rigid,Point joint,TerrainNoise.Volume v,
                             int xmin,int ymin,int zmin,int xmax,int ymax,int zmax){
        if(xmin>xmax||ymin>ymax||zmin>zmax)return;
        int x0=first(xmin,v.x(),v.stepX(),v.width()),x1=last(xmax,v.x(),v.stepX(),v.width());
        int y0=first(ymin,v.y(),v.stepY(),v.height()),y1=last(ymax,v.y(),v.stepY(),v.height());
        int z0=first(zmin,v.z(),v.stepZ(),v.depth()),z1=last(zmax,v.z(),v.stepZ(),v.depth());
        if(x0<=x1&&y0<=y1&&z0<=z1)spans.add(new Span(rigid,joint,x0,x1,y0,y1,z0,z1));
    }

    /** The ordinary stock caller has bounded coordinates. An unsupported
     * wrapping detached volume stays on its scalar route, without writing
     * any part of the supplied density array. */
    boolean addTo(float[] out,TerrainNoise.Volume v){
        if(out.length!=v.size())throw new IllegalArgumentException("density volume length");
        long vx=end(v.x(),v.stepX(),v.width()),vy=end(v.y(),v.stepY(),v.height()),vz=end(v.z(),v.stepZ(),v.depth());
        if(vx>Integer.MAX_VALUE||vy>Integer.MAX_VALUE||vz>Integer.MAX_VALUE)return false;
        var a=affected;
        if(a==null||a.maxX()<v.x()||a.minX()>vx||a.maxY()<v.y()||a.minY()>vy||a.maxZ()<v.z()||a.minZ()>vz)return true;
        // Native first clips volume candidates against the aggregate box
        // floored to sample boundaries. Its 64-entry small candidate lane
        // includes rectangular BURY/ENCAPSULATE supports; the larger lane
        // rejects radial misses before defining the touched column span.
        int vx0=v.x()+(int)Math.floorDiv(Math.max(0L,(long)a.minX()-v.x()),v.stepX())*v.stepX();
        int vy0=v.y()+(int)Math.floorDiv(Math.max(0L,(long)a.minY()-v.y()),v.stepY())*v.stepY();
        int vz0=v.z()+(int)Math.floorDiv(Math.max(0L,(long)a.minZ()-v.z()),v.stepZ())*v.stepZ();
        int vx1=v.x()+last(a.maxX(),v.x(),v.stepX(),v.width())*v.stepX();
        int vy1=v.y()+last(a.maxY(),v.y(),v.stepY(),v.height())*v.stepY();
        int vz1=v.z()+last(a.maxZ(),v.z(),v.stepZ(),v.depth())*v.stepZ();
        if(vx0>vx1||vy0>vy1||vz0>vz1)return true;
        var active=new ArrayList<Span>();int candidateRigids=0,candidateJoints=0;
        for(var r:rigids){
            int adjust=r.adjustment;if(adjust<BURY||adjust>ENCAPSULATE)continue;
            var b=r.box;int ground=b.minY()+r.groundDelta,radius=adjust==BURY?5:11;
            int low=switch(adjust){case BURY,BEARD_BOX->ground-11;case THIN->ground-12;default->b.minY()-11;};
            int high=switch(adjust){case BURY,THIN->ground+11;default->b.maxY()+11;};
            int xmin=b.minX()-radius,xmax=b.maxX()+radius,zmin=b.minZ()-radius,zmax=b.maxZ()+radius;
            if(low>high||xmin>vx1||xmax<vx0||low>vy1||high<vy0||zmin>vz1||zmax<vz0)continue;
            candidateRigids++;
            span(active,r,null,v,xmin,low,zmin,xmax,high,zmax);
        }
        for(var j:junctions){
            int xmin=j.x-12,xmax=j.x+11,ymin=j.groundY-12,ymax=j.groundY+11,zmin=j.z-12,zmax=j.z+11;
            if(xmin>vx1||xmax<vx0||ymin>vy1||ymax<vy0||zmin>vz1||zmax<vz0)continue;
            candidateJoints++;
            span(active,null,j,v,xmin,ymin,zmin,xmax,ymax,zmax);
        }
        if(active.isEmpty())return true;
        boolean radial=candidateRigids>64||candidateJoints>64;
        Span[] rows=active.toArray(Span[]::new);
        int x0=v.width(),x1=-1,z0=v.depth(),z1=-1;
        for(var row:rows){x0=Math.min(x0,row.x0);x1=Math.max(x1,row.x1);z0=Math.min(z0,row.z0);z1=Math.max(z1,row.z1);}
        float[] column=new float[v.height()];
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            int bx=v.x()+x*v.stepX(),bz=v.z()+z*v.stepZ(),lo=v.height(),hi=-1;
            for(var row:rows){
                if(x<row.x0||x>row.x1||z<row.z0||z>row.z1)continue;
                if(radial&&row.rigid!=null){
                    var r=row.rigid;
                    if(r.adjustment==BURY||r.adjustment==ENCAPSULATE){
                        long dx=gap(bx,r.box.minX(),r.box.maxX()),dz=gap(bz,r.box.minZ(),r.box.maxZ());
                        if(dx*dx+dz*dz>=(r.adjustment==BURY?36:144))continue;
                    }
                }
                lo=Math.min(lo,row.y0);hi=Math.max(hi,row.y1);
                contribute(column,row,bx,bz,v);
            }
            if(lo>hi)continue;
            int base=(x*v.depth()+z)*v.height();
            for(int y=lo;y<=hi;y++)out[base+y]+=column[y];
            Arrays.fill(column,lo,hi+1,0f);
        }
        return true;
    }

    private static void contribute(float[] column,Span s,int x,int z,TerrainNoise.Volume v){
        int lo=s.y0,hi=s.y1,step=v.stepY(),by=v.y()+lo*step;
        if(s.joint!=null){
            var j=s.joint;
            int at=CELLS+((z-j.z+12)*SIDE+x-j.x+12)*SIDE+by-j.groundY+12;
            for(int i=lo;i<=hi;i++,at+=step)column[i]+=KERNEL[at]*.4f;
            return;
        }
        var r=s.rigid;var b=r.box;
        int dx=gap(x,b.minX(),b.maxX()),dz=gap(z,b.minZ(),b.maxZ()),ground=b.minY()+r.groundDelta;
        float fx=dx,fz=dz,fx2=fx*fx,fz2=fz*fz;
        switch(r.adjustment){
            case BURY->{
                if(fx2+fz2>=36f)return;
                for(int i=lo;i<=hi;i++,by+=step){
                    float fy=(by-ground)/2f,d=fx2+fy*fy+fz2;
                    if(d<36f)column[i]+=1f-(float)Math.sqrt(d)/6f;
                }
            }
            case THIN->{
                int at=CELLS+((dz+12)*SIDE+dx+12)*SIDE+by-ground+12;
                for(int i=lo;i<=hi;i++,at+=step)column[i]+=KERNEL[at]*.8f;
            }
            case BEARD_BOX->{
                int at=((dz+12)*SIDE+dx+12)*SIDE+12;
                for(int i=lo;i<=hi;i++,by+=step){
                    int dy=gap(by,ground,b.maxY());
                    float offset=(by-ground)+.5f,d=fx2+offset*offset+fz2;
                    float value=-offset*(float)inverseSqrt(d/2f)/2f;
                    column[i]+=value*KERNEL[at+dy]*.8f;
                }
            }
            case ENCAPSULATE->{
                fx/=2f;fz/=2f;fx2=fx*fx;fz2=fz*fz;
                float horizontal=fx2+fz2;if(horizontal>=36f)return;
                float inside=(1f-(float)Math.sqrt(horizontal)/6f)*.8f;
                int in0=Math.max(lo,first(b.minY(),v.y(),step,v.height()));
                int in1=Math.min(hi,last(b.maxY(),v.y(),step,v.height()));
                int lowEnd=Math.min(hi,in0-1);
                for(int i=lo;i<=lowEnd;i++,by+=step){
                    float fy=(b.minY()-by)/2f,d=fx2+fy*fy+fz2;
                    if(d<36f)column[i]+=(1f-(float)Math.sqrt(d)/6f)*.8f;
                }
                for(int i=in0;i<=in1;i++)column[i]+=inside;
                int highStart=Math.max(lo,in1+1);by=v.y()+highStart*step;
                for(int i=highStart;i<=hi;i++,by+=step){
                    float fy=(by-b.maxY())/2f,d=fx2+fy*fy+fz2;
                    if(d<36f)column[i]+=(1f-(float)Math.sqrt(d)/6f)*.8f;
                }
            }
            default->throw new AssertionError("unclipped rigid adaptation");
        }
    }

    private static int gap(int value,int low,int high) { return Math.max(0,Math.max(low-value,value-high)); }

    private static float bury(float x,float y,float z) {
        float d=x*x+y*y+z*z;
        return d>=36f?0f:1f-(float)Math.sqrt(d)/6f;
    }

    private static float beard(int dx,int dy,int dz,int relativeY) {
        int a=dx+RADIUS,b=dy+RADIUS,c=dz+RADIUS;
        if(a<0||a>=SIDE||b<0||b>=SIDE||c<0||c>=SIDE) return 0f;
        int index=(c*SIDE+a)*SIDE+b;
        // Native bulk kernel's second half is the exact scalar contribution
        // when the kernel offset and ground offset agree (thin/junction).
        if(relativeY==dy)return KERNEL[CELLS+index];
        float y=relativeY+.5f,x=dx,z=dz,d=x*x+y*y+z*z;
        return (-y*(float)inverseSqrt(d/2f)/2f)*KERNEL[index];
    }

    private static double inverseSqrt(double n) {
        double x=Double.longBitsToDouble(6910469410427058090L-(Double.doubleToRawLongBits(n)>>1));
        return x*(1.5-.5*n*x*x);
    }

    private static float[] kernel() {
        float[] a=new float[CELLS*2];
        for(int z=0;z<SIDE;z++) for(int x=0;x<SIDE;x++) for(int y=0;y<SIDE;y++) {
            double dx=x-RADIUS,dy=y-RADIUS+.5,dz=z-RADIUS;
            a[(z*SIDE+x)*SIDE+y]=(float)StrictMath.pow(Math.E,-(dx*dx+dy*dy+dz*dz)/16.0);
        }
        for(int z=0;z<SIDE;z++){
            float dz=z-RADIUS,dz2=dz*dz;
            for(int x=0;x<SIDE;x++){
                float dx=x-RADIUS,dx2=dx*dx;
                for(int y=0;y<SIDE;y++){
                    float offset=y-RADIUS+.5f,d=dx2+offset*offset+dz2;
                    float v=-offset*(float)inverseSqrt(d/2f)/2f;
                    int index=(z*SIDE+x)*SIDE+y;
                    a[CELLS+index]=v*a[index];
                }
            }
        }
        return a;
    }
}
