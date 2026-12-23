package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockRaycast;
import calcite.game.BodyKinematics;
import calcite.game.Vec3;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.Function;

/** CAL-1136/CAL-1142: Living.fudge_from and portal.free_center, with native voxel joins. */
final class ResidentGrowthRoom {
    private static final double EPS=1e-7;
    // Ordinary stock, sub-4-block bodies use a tiny local grid. Refuse an outlying
    // shape workload rather than approximate its closest point or allocate without bound.
    private static final int MAX_CELLS=1<<22;
    private static final class Budget extends RuntimeException {}
    private ResidentGrowthRoom(){}

    static Vec3 settle(Vec3 feet,float oldW,float oldH,float w,float h,BlockRaycast.Border border,
                       Function<Aabb,List<BodyKinematics.Contact>> colliders){
        if(w>4F||h>4F||!(w>oldW||h>oldH))return null;
        var center=new Vec3(feet.x(),feet.y()+(double)oldH/2,feet.z());
        double wd=(double)Math.max(w-oldW,0F)+1e-6,hd=(double)Math.max(h-oldH,0F)+1e-6;
        var allowed=new Aabb(center.x()-wd/2,center.y()-hd/2,center.z()-wd/2,
                center.x()+wd/2,center.y()+hd/2,center.z()+wd/2);
        try{
            var point=freeCenter(allowed,center,w,h,border,colliders);
            if(point!=null)return new Vec3(point.x(),point.y()-(double)h/2,point.z());
            if(w>oldW&&h>oldH){
                var flat=new Aabb(center.x()-wd/2,center.y()-.5e-6,center.z()-wd/2,
                        center.x()+wd/2,center.y()+.5e-6,center.z()+wd/2);
                point=freeCenter(flat,center,w,oldH,border,colliders);
                if(point!=null)return new Vec3(point.x(),point.y()-(double)oldH/2+1e-6,point.z());
            }
            return null;
        }catch(Budget refused){return null;}
    }
    private static Vec3 freeCenter(Aabb allowed,Vec3 center,double w,double h,BlockRaycast.Border border,
                                   Function<Aabb,List<BodyKinematics.Contact>> colliders){
        var near=colliders.apply(allowed.inflate(w,h,w));if(near==null)throw new Budget();
        var grown=new ArrayList<Aabb>();
        for(var contact:near){
            var boxes=contact.shape().boxes();
            if(boxes.isEmpty())continue;
            Aabb bounds=boxes.getFirst();
            for(int i=1;i<boxes.size();i++)bounds=bounds.union(boxes.get(i));
            if(!border.contains(bounds))continue;
            for(var box:boxes)grown.add(box.inflate(w/2,h/2,w/2));
        }
        return closestFree(allowed,grown,center);
    }
    static Vec3 closestFree(Aabb allowed,List<Aabb> grown,Vec3 point){
        Cells expanded=Cells.empty();
        for(var box:grown)expanded=optimized(joined(expanded,Cells.of(box),true));
        var free=optimized(joined(Cells.of(allowed),expanded,false));
        Vec3 best=null;double distance=0;
        for(var box:mergedBoxes(free)){
            double x=clamp(point.x(),box.minX(),box.maxX()),y=clamp(point.y(),box.minY(),box.maxY()),
                    z=clamp(point.z(),box.minZ(),box.maxZ());
            double dx=x-point.x(),dy=y-point.y(),dz=z-point.z(),d=dx*dx+dy*dy+dz*dz;
            if(best==null||d<distance){best=new Vec3(x,y,z);distance=d;}
        }
        return best;
    }
    private static double clamp(double value,double lo,double hi){return value<lo?lo:Math.min(value,hi);}

    private record Cells(double[] xs,double[] ys,double[] zs,BitSet full){
        static Cells empty(){return new Cells(new double[]{0},new double[]{0},new double[]{0},new BitSet());}
        static Cells of(Aabb a){
            if(a.maxX()-a.minX()<EPS||a.maxY()-a.minY()<EPS||a.maxZ()-a.minZ()<EPS)return empty();
            var b=new BitSet(1);b.set(0);
            return new Cells(new double[]{a.minX(),a.maxX()},new double[]{a.minY(),a.maxY()},
                    new double[]{a.minZ(),a.maxZ()},b);
        }
        int nx(){return xs.length-1;}int ny(){return ys.length-1;}int nz(){return zs.length-1;}
        boolean at(int x,int y,int z){
            return x>=0&&y>=0&&z>=0&&x<nx()&&y<ny()&&z<nz()&&full.get((x*ny()+y)*nz()+z);
        }
    }
    private record Merged(double[] cuts,int[] first,int[] second){}
    private static boolean equal(double[] a,double[] b){
        if(a.length!=b.length)return false;
        for(int i=0;i<a.length;i++)if(a[i]!=b[i])return false;
        return true;
    }
    private static Merged cuts(double[] first,double[] second,boolean firstOnly,boolean secondOnly){
        if(first[first.length-1]<second[0]-EPS)return apart(first,second,false);
        if(second[second.length-1]<first[0]-EPS)return apart(second,first,true);
        if(equal(first,second)){
            int[] index=new int[first.length-1];for(int i=0;i<index.length;i++)index[i]=i;
            return new Merged(first,index,index);
        }
        return indirect(first,second,firstOnly,secondOnly);
    }
    private static Merged apart(double[] lower,double[] upper,boolean swap){
        var coords=Arrays.copyOf(lower,lower.length+upper.length);
        System.arraycopy(upper,0,coords,lower.length,upper.length);
        int[] a=new int[coords.length-1],b=new int[a.length];
        for(int i=0;i<lower.length;i++){a[i]=i;b[i]=-1;}
        for(int i=0;i<upper.length-1;i++){a[lower.length+i]=lower.length-1;b[lower.length+i]=i;}
        return new Merged(coords,swap?b:a,swap?a:b);
    }
    private static Merged indirect(double[] first,double[] second,boolean firstOnly,boolean secondOnly){
        int max=first.length+second.length,n=0,fi=0,si=0;
        double[] coords=new double[max];int[] a=new int[max],b=new int[max];
        while(fi<first.length||si<second.length){
            boolean outFirst=fi>=first.length,outSecond=si>=second.length;
            boolean choseFirst=!outFirst&&(outSecond||first[fi]<second[si]+EPS);
            if(choseFirst){fi++;if(!firstOnly&&(si==0||outSecond))continue;}
            else {si++;if(!secondOnly&&(fi==0||outFirst))continue;}
            double next=choseFirst?first[fi-1]:second[si-1];
            if(n>0&&coords[n-1]>=next-EPS){a[n-1]=fi-1;b[n-1]=si-1;}
            else{coords[n]=next;a[n]=fi-1;b[n]=si-1;n++;}
        }
        if(n==0)n=1; // Shapes.empty has its single cut at 0.
        return new Merged(Arrays.copyOf(coords,n),Arrays.copyOf(a,n-1),Arrays.copyOf(b,n-1));
    }
    private static Cells joined(Cells a,Cells b,boolean union){
        if(a.full.isEmpty())return union?b:Cells.empty();
        if(b.full.isEmpty())return a;
        var x=cuts(a.xs,b.xs,true,union);var y=cuts(a.ys,b.ys,true,union);var z=cuts(a.zs,b.zs,true,union);
        int nx=x.first.length,ny=y.first.length,nz=z.first.length;
        long count=(long)nx*ny*nz;if(count>MAX_CELLS)throw new Budget();
        var full=new BitSet((int)count);int i=0;
        for(int cx=0;cx<nx;cx++)for(int cy=0;cy<ny;cy++)for(int cz=0;cz<nz;cz++,i++){
            boolean f=a.at(x.first[cx],y.first[cy],z.first[cz]),g=b.at(x.second[cx],y.second[cy],z.second[cz]);
            if(union?f||g:f&&!g)full.set(i);
        }
        return new Cells(x.cuts,y.cuts,z.cuts,full);
    }
    private static Cells optimized(Cells c){
        var out=Cells.empty();
        for(var box:mergedBoxes(c))out=joined(out,Cells.of(box),true);
        return out;
    }
    // BitSetDiscreteVoxelShape.forAllBoxes: y then x then z; grow complete strips in x,
    // then rectangles in y. This order determines which equal-distance point wins.
    private static List<Aabb> mergedBoxes(Cells c){
        var out=new ArrayList<Aabb>();int nx=c.nx(),ny=c.ny(),nz=c.nz();
        var bits=(BitSet)c.full.clone();
        for(int y=0;y<ny;y++)for(int x=0;x<nx;x++){
            int start=-1;
            for(int z=0;z<=nz;z++){
                boolean here=z<nz&&bits.get((x*ny+y)*nz+z);
                if(here){if(start<0)start=z;}
                else if(start>=0){
                    int ex=x,ey=y;clear(bits,ny,nz,start,z,x,y);
                    while(strip(bits,nx,ny,nz,start,z,ex+1,y)){clear(bits,ny,nz,start,z,ex+1,y);ex++;}
                    while(rect(bits,nx,ny,nz,x,ex+1,start,z,ey+1)){
                        for(int cx=x;cx<=ex;cx++)clear(bits,ny,nz,start,z,cx,ey+1);
                        ey++;
                    }
                    out.add(new Aabb(c.xs[x],c.ys[y],c.zs[start],c.xs[ex+1],c.ys[ey+1],c.zs[z]));start=-1;
                }
            }
        }
        return out;
    }
    private static boolean strip(BitSet bits,int nx,int ny,int nz,int start,int end,int x,int y){
        if(x>=nx||y>=ny)return false;
        int offset=(x*ny+y)*nz;
        return bits.nextClearBit(offset+start)>=offset+end;
    }
    private static boolean rect(BitSet bits,int nx,int ny,int nz,int x0,int x1,int start,int end,int y){
        for(int x=x0;x<x1;x++)if(!strip(bits,nx,ny,nz,start,end,x,y))return false;
        return true;
    }
    private static void clear(BitSet bits,int ny,int nz,int start,int end,int x,int y){
        int offset=(x*ny+y)*nz;bits.clear(offset+start,offset+end);
    }
}
