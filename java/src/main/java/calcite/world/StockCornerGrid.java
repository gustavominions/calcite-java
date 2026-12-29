package calcite.world;

/** Interpolation inputs kept for one bulk fill. Index order is X/Z/Y, as in sampler.corners_of. */
final class StockCornerGrid {
    static final int LIMIT=65_536;
    private static final StockCornerGrid UNKEPT=new StockCornerGrid(0,0,0,1,1,1,0,0,0);
    static final class Scope {
        private final TerrainNoise.Volume whole;
        private final StockCornerGrid[] slots;
        private final NativeTerrainCorners given;
        private int remaining=LIMIT;

        Scope(TerrainNoise.Volume whole,int slots) {this(whole,slots,null);}
        Scope(TerrainNoise.Volume whole,int slots,NativeTerrainCorners given) {
            this.whole=whole;this.given=given;
            this.slots=new StockCornerGrid[slots];
        }

        StockCornerGrid get(int slot,int sx,int sy,int sz) {
            StockCornerGrid grid=slots[slot];
            if(grid==null) {
                grid=create(whole,sx,sy,sz,remaining);
                slots[slot]=grid==null?UNKEPT:grid;
                if(grid!=null) {
                    remaining-=grid.values.length;
                    if(given!=null){
                        int nx=grid.values.length/(grid.ny*grid.nz);
                        given.preload(slot,sx,sy,sz,grid.x,grid.y,grid.z,nx,grid.ny,grid.nz,grid.values);
                        java.util.Arrays.fill(grid.present,-1L);
                    }
                }else if(given!=null)throw new IllegalArgumentException("stock given corners exceed CPU grid budget");
            }
            return grid==UNKEPT?null:grid;
        }
    }

    private final int x,y,z,sx,sy,sz,nx,ny,nz;
    private final float[] values;
    private final long[] present;
    // Native blocks evaluates the corner edges once for each X/Z column,
    // then works upward through those edges. Retain only the current column.
    private int edgeX,edgeZ,x0,x1,z0,z1;
    private float xWeight,zWeight;
    private float[] edges;
    private long[] edgePresent;

    private StockCornerGrid(int x,int y,int z,int sx,int sy,int sz,int nx,int ny,int nz) {
        this.x=x; this.y=y; this.z=z; this.sx=sx; this.sy=sy; this.sz=sz; this.nx=nx; this.ny=ny; this.nz=nz;
        values=new float[nx*ny*nz];
        present=new long[(values.length+63)>>>6];
    }

    private static StockCornerGrid create(TerrainNoise.Volume v,int sx,int sy,int sz,int limit) {
        long minX=first(v.x(),sx), minY=first(v.y(),sy), minZ=first(v.z(),sz);
        long maxX=last(v.x(),v.stepX(),v.width(),sx), maxY=last(v.y(),v.stepY(),v.height(),sy),
                maxZ=last(v.z(),v.stepZ(),v.depth(),sz);
        if(minX<Integer.MIN_VALUE||minY<Integer.MIN_VALUE||minZ<Integer.MIN_VALUE||
                maxX>Integer.MAX_VALUE-sx||maxY>Integer.MAX_VALUE-sy||maxZ>Integer.MAX_VALUE-sz) return null;
        long nx=(maxX-minX)/sx+1, ny=(maxY-minY)/sy+1, nz=(maxZ-minZ)/sz+1;
        if(nx>limit || ny>limit/nx || nz>limit/(nx*ny)) return null;
        return new StockCornerGrid((int)minX,(int)minY,(int)minZ,sx,sy,sz,(int)nx,(int)ny,(int)nz);
    }

    private static long first(long p,int step) { return p-Math.floorMod(p,step); }
    private static long last(int p,int step,int count,int cell) {
        long end=p+(count-1L)*step;
        return end+Math.floorMod(-end,cell);
    }

    float sample(ClimateRouter.Context context,int src,int bx,int by,int bz) {
        // The caller has established that this is a corner of the whole volume.
        return sampleAt(context,src,(bx-x)/sx,(by-y)/sy,(bz-z)/sz);
    }

    private float sampleAt(ClimateRouter.Context context,int src,int ix,int iy,int iz) {
        int i=(ix*nz+iz)*ny+iy;
        long bit=1L<<(i&63);
        if((present[i>>>6]&bit)==0) {
            values[i]=context.asVolume(src,x+ix*sx,y+iy*sy,z+iz*sz);
            present[i>>>6]|=bit;
        }
        return values[i];
    }

    /** Dense, unit-step three-axis native interpolation. Corners and edges
     * are lazy, so a range/zero-multiply does not evaluate another branch. */
    float denseSample(ClimateRouter.Context context,int src,int bx,int by,int bz) {
        prepareEdges(bx,bz);
        int dy=by-y,iy=dy/sy;
        float a=edge(context,src,iy);
        float b=edge(context,src,Math.min(iy+1,ny-1));
        return a+(b-a)*(1f/sy)*(dy%sy);
    }

    /** The native blocks kernel computes one slope per vertical cell, not
     * once per block. A masked Java lane requests exactly its live cells. */
    void denseColumn(ClimateRouter.Context context,int src,int bx,int by,int bz,int mask,float[] out) {
        prepareEdges(bx,bz);
        int before=-1;
        float a=0f,slope=0f;
        for(int m=mask;m!=0;m&=m-1) {
            int i=Integer.numberOfTrailingZeros(m),dy=by-y+i,iy=dy/sy;
            if(iy!=before) {
                a=edge(context,src,iy);
                float b=edge(context,src,Math.min(iy+1,ny-1));
                slope=(b-a)*(1f/sy);
                before=iy;
            }
            out[i]=a+slope*(dy%sy);
        }
    }

    private void prepareEdges(int bx,int bz) {
        if(edges==null || bx!=edgeX || bz!=edgeZ) {
            if(edges==null){edges=new float[ny];edgePresent=new long[(ny+63)>>>6];}
            else java.util.Arrays.fill(edgePresent,0L);
            edgeX=bx;edgeZ=bz;
            int dx=bx-x,dz=bz-z;
            x0=dx/sx;z0=dz/sz;
            x1=Math.min(x0+1,nx-1);z1=Math.min(z0+1,nz-1);
            xWeight=(float)(dx%sx)/sx;zWeight=(float)(dz%sz)/sz;
        }
    }

    private float edge(ClimateRouter.Context context,int src,int iy) {
        long bit=1L<<(iy&63);
        if((edgePresent[iy>>>6]&bit)==0) {
            float a=(1f-xWeight)*sampleAt(context,src,x0,iy,z0)+xWeight*sampleAt(context,src,x1,iy,z0);
            float b=(1f-xWeight)*sampleAt(context,src,x0,iy,z1)+xWeight*sampleAt(context,src,x1,iy,z1);
            edges[iy]=(1f-zWeight)*a+zWeight*b;
            edgePresent[iy>>>6]|=bit;
        }
        return edges[iy];
    }
}
