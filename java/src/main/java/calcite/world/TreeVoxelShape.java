package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Collection;
import java.util.List;

/** Native worldgen.shapes Shape.full, a bounded private finishing shape. */
final class TreeVoxelShape {
    private static final int MAX_CELLS=1<<20;
    final int minX,minY,minZ,xs,ys,zs;
    private final boolean[] full;
    TreeVoxelShape(int minX,int minY,int minZ,int xs,int ys,int zs){
        this.minX=minX;this.minY=minY;this.minZ=minZ;this.xs=xs;this.ys=ys;this.zs=zs;
        full=new boolean[Math.multiplyExact(Math.multiplyExact(xs,ys),zs)];
    }
    static TreeVoxelShape bounded(List<? extends Collection<Pos>> rows){
        int loX=Integer.MAX_VALUE,loY=loX,loZ=loX,hiX=Integer.MIN_VALUE,hiY=hiX,hiZ=hiX;
        for(var group:rows)for(var p:group){
            loX=Math.min(loX,p.x());loY=Math.min(loY,p.y());loZ=Math.min(loZ,p.z());
            hiX=Math.max(hiX,p.x());hiY=Math.max(hiY,p.y());hiZ=Math.max(hiZ,p.z());
        }
        long x=(long)hiX-loX+1,y=(long)hiY-loY+1,z=(long)hiZ-loZ+1;
        if(x<=0||y<=0||z<=0||x>MAX_CELLS||y>MAX_CELLS||z>MAX_CELLS||x*y>MAX_CELLS||x*y*z>MAX_CELLS)
            return null;
        return new TreeVoxelShape(loX,loY,loZ,(int)x,(int)y,(int)z);
    }
    boolean inside(int x,int y,int z){
        return x>=minX&&y>=minY&&z>=minZ&&(long)x-minX<xs&&(long)y-minY<ys&&(long)z-minZ<zs;
    }
    private int local(int x,int y,int z){return (x*ys+y)*zs+z;}
    boolean occupied(int x,int y,int z){return full[local(x-minX,y-minY,z-minZ)];}
    void fill(int x,int y,int z){full[local(x-minX,y-minY,z-minZ)]=true;}
    void fill(Pos p){fill(p.x(),p.y(),p.z());}
    @FunctionalInterface interface Face{void face(Pos pos,int direction);}
    void faces(Face receiver){
        // Native update_edges: z lines x/y, y lines z/x, x lines y/z.
        for(int x=0;x<xs;x++)for(int y=0;y<ys;y++)line(receiver,x,y,0,zs,2);
        for(int z=0;z<zs;z++)for(int x=0;x<xs;x++)line(receiver,x,0,z,ys,1);
        for(int y=0;y<ys;y++)for(int z=0;z<zs;z++)line(receiver,0,y,z,xs,0);
    }
    private void line(Face receiver,int x,int y,int z,int size,int axis){
        int negative=axis==0?4:axis==1?0:2;
        int at=local(x,y,z),stride=axis==0?ys*zs:axis==1?zs:1;
        boolean prior=false;
        for(int i=0;i<=size;i++,at+=stride){
            boolean now=i!=size&&full[at];
            if(now!=prior){
                int k=now?i:i-1;
                // Only an actual face creates a Pos (not every shape cell).
                receiver.face(new Pos(minX+(axis==0?k:x),minY+(axis==1?k:y),minZ+(axis==2?k:z)),
                        now?negative:negative^1);
            }
            prior=now;
        }
    }
}
