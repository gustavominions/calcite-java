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

    private final int x,y,z,sx,sy,sz,ny,nz;
    private final float[] values;
    private final long[] present;

    private StockCornerGrid(int x,int y,int z,int sx,int sy,int sz,int nx,int ny,int nz) {
        this.x=x; this.y=y; this.z=z; this.sx=sx; this.sy=sy; this.sz=sz; this.ny=ny; this.nz=nz;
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
        int i=(((bx-x)/sx)*nz+(bz-z)/sz)*ny+(by-y)/sy;
        long bit=1L<<(i&63);
        if((present[i>>>6]&bit)==0) {
            values[i]=context.asVolume(src,bx,by,bz);
            present[i>>>6]|=bit;
        }
        return values[i];
    }
}
