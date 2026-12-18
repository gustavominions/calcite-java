package calcite.world;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;

/** The original finite cached quart-zoom preflight when subtracting the two-block border can wrap. */
final class SurfaceBiomeEdge {
    private static final int SIDE=6;
    private SurfaceBiomeEdge() {}

    static void verify(ClimateBiomeSource.Resolver biomes,int cx,int cz,NoiseTerrain.Level level) {
        int bx=cx<<4,bz=cz<<4;
        if(bx!=Integer.MIN_VALUE&&bz!=Integer.MIN_VALUE) return;

        // Dimension bounds have already been validated. This is at most 6 × 6 × 1018 quarts.
        int lowQ=level.minY()>>2, highQ=(level.topExclusive()>>2)-1;
        int qx0=(cx<<2)-1,qz0=(cz<<2)-1,qy0=lowQ-1,ys=highQ-lowQ+3;
        String[] grid=new String[SIDE*SIDE*ys];
        var chunks=new ArrayList<List<String>>();
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            chunks.add(biomes.chunk(new ChunkPos(cx+dx,cz+dz),level.minY(),level.height()));
        for(int x=0;x<SIDE;x++) for(int z=0;z<SIDE;z++) {
            int qx=qx0+x,qz=qz0+z;
            int dx=(qx>>2)-cx+1,dz=(qz>>2)-cz+1;
            var source=chunks.get(dz*3+dx);
            for(int y=0;y<ys;y++) {
                int qy=Math.clamp(qy0+y,lowQ,highQ);
                int at=(((qy>>2)-(level.minY()>>4))<<6)|((qx&3)<<4)|((qy&3)<<2)|(qz&3);
                grid[index(x,y,z,ys)]=source.get(at);
            }
        }
        int cachedDoubles=3*grid.length;
        for(int section=0;section<level.height()/16;section++) {
            int local=section*4, yBase=level.minY()+section*16;
            String first=grid[index(1,local+1,1,ys)];
            boolean uniform=true;
            for(int qx=0;qx<SIDE&&uniform;qx++) for(int qz=0;qz<SIDE&&uniform;qz++)
                for(int qy=0;qy<SIDE&&uniform;qy++) uniform=first.equals(grid[index(qx,local+qy,qz,ys)]);
            if(uniform) continue;
            for(int qx=0;qx<5;qx++) for(int qz=0;qz<5;qz++) for(int qy=0;qy<5;qy++) {
                if(uniformCell(grid,qx,local+qy,qz,ys)) continue;
                int x0=Math.max(0,qx*4-2),x1=Math.min(16,qx*4+2);
                int y0=Math.max(0,qy*4-2),y1=Math.min(16,qy*4+2);
                int z0=Math.max(0,qz*4-2),z1=Math.min(16,qz*4+2);
                for(int x=x0;x<x1;x++) for(int z=z0;z<z1;z++) for(int y=y0;y<y1;y++) {
                    int px=((bx+x-2)>>2)-qx0, py=((yBase+y-2)>>2)-qy0, pz=((bz+z-2)>>2)-qz0;
                    for(int corner=0;corner<8;corner++) {
                        int xx=px+((corner>>2)&1),yy=py+((corner>>1)&1),zz=pz+(corner&1);
                        int at=3*index(xx,yy,zz,ys);
                        if(at<0||at+2>=cachedDoubles) {
                            throw new CompletionException(new ArrayIndexOutOfBoundsException(
                                    "Index "+at+" out of bounds for length "+cachedDoubles));
                        }
                    }
                }
            }
        }
    }

    private static boolean uniformCell(String[] grid,int x,int y,int z,int ys) {
        String first=grid[index(x,y,z,ys)];
        for(int corner=1;corner<8;corner++) {
            int xx=x+((corner>>2)&1),yy=y+((corner>>1)&1),zz=z+(corner&1);
            if(!first.equals(grid[index(xx,yy,zz,ys)])) return false;
        }
        return true;
    }

    private static int index(int x,int y,int z,int ys) { return (x*SIDE+z)*ys+y; }
}
