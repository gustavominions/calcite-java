package calcite.world;

/** Shared gradient permutation and the 26.4.1 point/volume rounding order. */
final class NoiseLattice {
    private static final float[] GX = {1,-1,1,-1,1,-1,1,-1,0,0,0,0,1,0,-1,0};
    private static final float[] GY = {1,1,-1,-1,0,0,0,0,1,-1,1,-1,1,-1,1,-1};
    private static final float[] GZ = {0,0,0,0,1,1,-1,-1,1,1,-1,-1,0,1,0,-1};
    private static final double F2 = 0.3660254037844386, G2 = 0.21132486540518713;
    private static final double F3 = 0.3333333333333333, G3 = 0.16666666666666666;
    private static final double WRAP = 33554432.0, HALF = 16777215.999999998;
    private final byte[] p = new byte[256];
    private final double dx, dy, dz;

    NoiseLattice(WorldgenRandomBits random, boolean discardOffset) {
        double scale = discardOffset ? 0.0 : 256.0;
        dx = random.nextDouble() * scale;
        dy = random.nextDouble() * scale;
        dz = random.nextDouble() * scale;
        for (int i = 0; i < p.length; i++) p[i] = (byte)i;
        for (int i = 0; i < p.length; i++) {
            int j = i + random.nextInt(p.length - i);
            byte value = p[i]; p[i] = p[j]; p[j] = value;
        }
    }

    NativeNoiseLayers.Layer nativeLayer(double frequency,float amp,double fudge,boolean simplex) {
        return new NativeNoiseLayers.Layer(p.clone(),dx,dy,simplex?0.0:dz,frequency,amp,fudge,simplex);
    }

    static double wrap(double x) {
        if (x >= -HALF && x < HALF) return x;
        return x - Math.floor(x / WRAP + 0.5) * WRAP;
    }
    private static int floor(double x) { return (int) Math.floor(x); }
    private int p(int i) { return p[i & 255] & 255; }

    float perlin(double x, double y, double z, boolean smeared, double fudge, boolean volume) {
        double px = wrap(x) + dx, py = wrap(y) + dy, pz = wrap(z) + dz;
        int fx = floor(px), fy = floor(py), fz = floor(pz);
        float rx = (float) (px - fx), rz = (float) (pz - fz);
        double yr = py - fy;
        float smoothY = (float) yr;
        if (smeared) {
            double limit = y >= 0.0 && y < yr ? y : yr;
            yr -= (double) floor(limit / fudge + (double) 1.0e-7f) * fudge;
        }
        return sample(fx, fy, fz, rx, (float) yr, rz, smoothY, volume);
    }

    private float sample(int x, int y, int z, float rx, float ry, float rz, float smoothY, boolean volume) {
        int x0 = p(x), x1 = p(x + 1), xy00 = p(x0 + y), xy01 = p(x0 + y + 1);
        int xy10 = p(x1 + y), xy11 = p(x1 + y + 1);
        float rx1 = rx - 1.0f, ry1 = ry - 1.0f, rz1 = rz - 1.0f;
        float dx0 = dot(p(xy00+z), rx, ry, rz, volume);
        float dx1 = dot(p(xy10+z), rx1, ry, rz, volume);
        float dx2 = dot(p(xy01+z), rx, ry1, rz, volume);
        float dx3 = dot(p(xy11+z), rx1, ry1, rz, volume);
        float dx4 = dot(p(xy00+z+1), rx, ry, rz1, volume);
        float dx5 = dot(p(xy10+z+1), rx1, ry, rz1, volume);
        float dx6 = dot(p(xy01+z+1), rx, ry1, rz1, volume);
        float dx7 = dot(p(xy11+z+1), rx1, ry1, rz1, volume);
        float ax = smooth(rx), ay = smooth(smoothY), az = smooth(rz);
        return lerp(az, lerp(ay, lerp(ax, dx0, dx1), lerp(ax, dx2, dx3)),
                lerp(ay, lerp(ax, dx4, dx5), lerp(ax, dx6, dx7)));
    }

    /** Native lattice volume's per-axis work and contiguous Y-cell
     * runs. One bounded loan is reused across the stack's octaves. */
    private static final boolean CELL_RECTANGLES=Boolean.getBoolean("calcite.referenceNativeCellRectangles");
    private static final boolean COUNT_CELL_RECTANGLES=Boolean.getBoolean("calcite.countNativeCellRectangles");
    record CellCounts(long columnRuns,long rectangleRuns,long groupedOctaves){
        long omittedPermutations(){return 12*(columnRuns-rectangleRuns);}
    }
    record VectorCounts(long active,long vector,long calls){}
    static final class VolumeScratch{
        private final boolean stockVectorOwner;
        private long activeLanes,vectorLanes,vectorCalls;
        VolumeScratch(){this(false);}
        VolumeScratch(boolean stockVectorOwner){this.stockVectorOwner=stockVectorOwner;}
        VectorCounts vectors(){return new VectorCounts(activeLanes,vectorLanes,vectorCalls);}
        int[] yCells=new int[0],runEnd=new int[0],x0=new int[0],x1=new int[0],zCell=new int[0];
        float[] yr=new float[0],ay=new float[0],xr=new float[0],ax=new float[0],zr=new float[0],az=new float[0];
        // Private per-layer shape, reset from prepared axes every call.
        int[] xCells,xEnds,zEnds;
        long countedColumns,countedRectangles,countedOctaves;
        void prepareRectangles(){
            if(xCells==null){xCells=new int[5];xEnds=new int[5];zEnds=new int[5];}
        }
        CellCounts cellCounts(){return new CellCounts(countedColumns,countedRectangles,countedOctaves);}
        void prepare(TerrainNoise.Volume v){
            if(yCells.length<v.height()){
                int n=v.height();yCells=new int[n];runEnd=new int[n];yr=new float[n];ay=new float[n];
            }
            if(x0.length<v.width()){
                int n=v.width();x0=new int[n];x1=new int[n];xr=new float[n];ax=new float[n];
            }
            if(zCell.length<v.depth()){
                int n=v.depth();zCell=new int[n];zr=new float[n];az=new float[n];
            }
        }
    }

    /** Exact scalar JVM counterpart of native Lattice.perlin_volume_scaled
     * and perlin_vol_3d's axis-prepared, masked cell-run kernel. The
     * XZ partial and Y contribution retain original f32 operation order.
     * No new permutation, sampled result cache or approximating math. */
    void addVolume(TerrainNoise.Volume v,double xz,double ys,float amplitude,boolean smeared,double fudge,
                   float[] out,byte[] mask,VolumeScratch s){
        s.prepare(v);int nx=v.width(),ny=v.height(),nz=v.depth();
        // The optional module is a pure lane evaluator for this
        // existing admitted finite stock volume, not a point/noise
        // constructor, permutation or cell-cache replacement. Do not
        // combine the independent rejected rectangle reference.
        NoiseVolumeVectors.Kernel vectors=s.stockVectorOwner&&!CELL_RECTANGLES&&!smeared&&nx<=5&&nz<=5&&ny<=49
                &&Math.abs(xz)<=64&&Math.abs(ys)<=64&&Math.abs(amplitude)<=1e6f
                &&v.y()>=-64&&(long)v.y()+(ny-1L)*v.stepY()<=320
                &&v.x()>=-30_000_000&&(long)v.x()+(nx-1L)*v.stepX()<=30_000_000
                &&v.z()>=-30_000_000&&(long)v.z()+(nz-1L)*v.stepZ()<=30_000_000
                ?NoiseVolumeVectors.KERNEL:null;
        // The source 5x5 corner kernel owns this bounded ordinary
        // normal lattice. Other shapes/smeared/foreign numeric cases
        // keep the exact former Y-run path.
        boolean rectangles=CELL_RECTANGLES&&!smeared&&nx<=5&&nz<=5&&ny<=49&&nx*nz>1
                &&Double.isFinite(xz)&&Double.isFinite(ys)&&Float.isFinite(amplitude);
        if(rectangles)s.prepareRectangles();
        for(int y=0;y<ny;y++){
            double original=(v.y()+y*v.stepY())*ys,py=wrap(original)+dy;
            int fy=floor(py);double fraction=py-fy;
            s.yCells[y]=fy;s.ay[y]=smooth((float)fraction);
            if(smeared){
                double limit=original>=0.0&&original<fraction?original:fraction;
                fraction-=(double)floor(limit/fudge+(double)1.0e-7f)*fudge;
            }
            s.yr[y]=(float)fraction;
        }
        for(int start=0;start<ny;){
            int end=start+1;while(end<ny&&s.yCells[end]==s.yCells[start])end++;
            s.runEnd[start]=end;start=end;
        }
        for(int x=0;x<nx;x++){
            double px=wrap((v.x()+x*v.stepX())*xz)+dx;
            int fx=floor(px);float rx=(float)(px-fx);
            s.x0[x]=p(fx);s.x1[x]=p(fx+1);s.xr[x]=rx;s.ax[x]=smooth(rx);
            if(rectangles)s.xCells[x]=fx;
        }
        for(int z=0;z<nz;z++){
            double pz=wrap((v.z()+z*v.stepZ())*xz)+dz;
            int fz=floor(pz);float rz=(float)(pz-fz);
            s.zCell[z]=fz;s.zr[z]=rz;s.az[z]=smooth(rz);
        }
        if(rectangles){
            int xRuns=axisRuns(s.xCells,s.xEnds,nx),zRuns=axisRuns(s.zCell,s.zEnds,nz);
            if(xRuns<nx||zRuns<nz){
                addCellRectangles(nx,ny,nz,amplitude,out,mask,s);
                return;
            }
        }
        // Public Java volume order is X/Z/Y. Axis values and each Y
        // run's prepared gradient terms belong to only this lattice.
        for(int x=0;x<nx;x++){
            int x0=s.x0[x],x1=s.x1[x];float rx=s.xr[x],rx1=rx-1f,ax=s.ax[x];
            for(int z=0;z<nz;z++){
                int fz=s.zCell[z],off=(x*nz+z)*ny;float rz=s.zr[z],rz1=rz-1f,az=s.az[z];
                for(int start=0;start<ny;){
                    int end=s.runEnd[start];
                    if(mask!=null){
                        int y=start;while(y<end&&mask[off+y]==0)y++;
                        if(y==end){start=end;continue;}
                    }
                    int fy=s.yCells[start],xy00=p(x0+fy),xy01=p(x0+fy+1),xy10=p(x1+fy),xy11=p(x1+fy+1);
                    int g000=p(xy00+fz)&15,g100=p(xy10+fz)&15,g010=p(xy01+fz)&15,g110=p(xy11+fz)&15,
                            g001=p(xy00+fz+1)&15,g101=p(xy10+fz+1)&15,g011=p(xy01+fz+1)&15,g111=p(xy11+fz+1)&15;
                    float d000=GX[g000]*rx+GZ[g000]*rz,d100=GX[g100]*rx1+GZ[g100]*rz,
                            d010=GX[g010]*rx+GZ[g010]*rz,d110=GX[g110]*rx1+GZ[g110]*rz,
                            d001=GX[g001]*rx+GZ[g001]*rz1,d101=GX[g101]*rx1+GZ[g101]*rz1,
                            d011=GX[g011]*rx+GZ[g011]*rz1,d111=GX[g111]*rx1+GZ[g111]*rz1;
                    float y000=GY[g000],y100=GY[g100],y010=GY[g010],y110=GY[g110],
                            y001=GY[g001],y101=GY[g101],y011=GY[g011],y111=GY[g111];
                    int scalarStart=start;
                    if(vectors!=null&&end-start>=NoiseVolumeVectors.LANES){
                        scalarStart=vectors.addRun(out,mask,off,s.yr,s.ay,start,end,amplitude,ax,az,
                                d000,d100,d010,d110,d001,d101,d011,d111,
                                y000,y100,y010,y110,y001,y101,y011,y111);
                        if(NoiseVolumeVectors.COUNT&&scalarStart>start)s.vectorCalls++;
                    }
                    if(NoiseVolumeVectors.COUNT&&s.stockVectorOwner){
                        for(int y=start;y<end;y++)if(mask==null||mask[off+y]!=0){
                            s.activeLanes++;if(y<scalarStart)s.vectorLanes++;
                        }
                    }
                    for(int y=scalarStart;y<end;y++)if(mask==null||mask[off+y]!=0){
                        float ry=s.yr[y],ry1=ry-1f,ay=s.ay[y];
                        float value=lerp(az,lerp(ay,lerp(ax,d000+y000*ry,d100+y100*ry),lerp(ax,d010+y010*ry1,d110+y110*ry1)),
                                lerp(ay,lerp(ax,d001+y001*ry,d101+y101*ry),lerp(ax,d011+y011*ry1,d111+y111*ry1)));
                        out[off+y]+=amplitude*value;
                    }
                    start=end;
                }
            }
        }
    }

    private static int axisRuns(int[] cells,int[] ends,int n){
        int runs=0;
        for(int i=0;i<n;){
            int end=i+1;while(end<n&&cells[end]==cells[i])end++;
            ends[i]=end;runs++;i=end;
        }
        return runs;
    }

    /** Native stack_vol_3d_5x5_core's same_x/same_z cell:
     * one set of permutation/gradient indices over a whole incident
     * XZ rectangle and Y-cell run. Split at actual axis cell boundaries,
     * e.g. a wrap or signed seam; no result from another lattice, layer,
     * volume or mask is retained. Every live lane still evaluates its
     * own f32 XZ partial, Y contribution and original lerp order. */
    private void addCellRectangles(int nx,int ny,int nz,float amplitude,float[] out,byte[] mask,VolumeScratch s){
        if(COUNT_CELL_RECTANGLES)s.countedOctaves++;
        for(int xs=0;xs<nx;){
            int xe=s.xEnds[xs],x0=s.x0[xs],x1=s.x1[xs];
            for(int zs=0;zs<nz;){
                int ze=s.zEnds[zs],fz=s.zCell[zs];
                for(int start=0;start<ny;){
                    int end=s.runEnd[start];
                    // The bounded XZ tile has at most 25 incident
                    // columns. A run with no active point does not
                    // read any gradient or output data.
                    int live=(1<<((xe-xs)*(ze-zs)))-1;
                    if(mask!=null){
                        live=0;int bit=0;
                        for(int x=xs;x<xe;x++)for(int z=zs;z<ze;z++,bit++){
                            int off=(x*nz+z)*ny,y=start;
                            while(y<end&&mask[off+y]==0)y++;
                            if(y!=end)live|=1<<bit;
                        }
                    }
                    if(live==0){start=end;continue;}
                    if(COUNT_CELL_RECTANGLES){s.countedColumns+=Integer.bitCount(live);s.countedRectangles++;}
                    int fy=s.yCells[start],xy00=p(x0+fy),xy01=p(x0+fy+1),xy10=p(x1+fy),xy11=p(x1+fy+1);
                    int g000=p(xy00+fz)&15,g100=p(xy10+fz)&15,g010=p(xy01+fz)&15,g110=p(xy11+fz)&15,
                            g001=p(xy00+fz+1)&15,g101=p(xy10+fz+1)&15,g011=p(xy01+fz+1)&15,g111=p(xy11+fz+1)&15;
                    float y000=GY[g000],y100=GY[g100],y010=GY[g010],y110=GY[g110],
                            y001=GY[g001],y101=GY[g101],y011=GY[g011],y111=GY[g111];
                    int bit=0;
                    for(int x=xs;x<xe;x++){
                        float rx=s.xr[x],rx1=rx-1f,ax=s.ax[x];
                        for(int z=zs;z<ze;z++,bit++){
                            if((live&(1<<bit))==0)continue;
                            int off=(x*nz+z)*ny;float rz=s.zr[z],rz1=rz-1f,az=s.az[z];
                            float d000=GX[g000]*rx+GZ[g000]*rz,d100=GX[g100]*rx1+GZ[g100]*rz,
                                    d010=GX[g010]*rx+GZ[g010]*rz,d110=GX[g110]*rx1+GZ[g110]*rz,
                                    d001=GX[g001]*rx+GZ[g001]*rz1,d101=GX[g101]*rx1+GZ[g101]*rz1,
                                    d011=GX[g011]*rx+GZ[g011]*rz1,d111=GX[g111]*rx1+GZ[g111]*rz1;
                            for(int y=start;y<end;y++)if(mask==null||mask[off+y]!=0){
                                float ry=s.yr[y],ry1=ry-1f,ay=s.ay[y];
                                float value=lerp(az,lerp(ay,lerp(ax,d000+y000*ry,d100+y100*ry),lerp(ax,d010+y010*ry1,d110+y110*ry1)),
                                        lerp(ay,lerp(ax,d001+y001*ry,d101+y101*ry),lerp(ax,d011+y011*ry1,d111+y111*ry1)));
                                out[off+y]+=amplitude*value;
                            }
                        }
                    }
                    start=end;
                }
                zs=ze;
            }
            xs=xe;
        }
    }

    float simplex(double x, double y) {
        return (float) simplexExact(x,y);
    }

    double simplexExact(double x, double y) {
        double xin = x + dx, yin = y + dy, s = (xin + yin) * F2;
        int i = floor(xin + s), j = floor(yin + s);
        double t = (i + j) * G2, x0 = xin - (i - t), y0 = yin - (j - t);
        int i1 = x0 > y0 ? 1 : 0, j1 = 1 - i1;
        double x1 = x0 - i1 + G2, y1 = y0 - j1 + G2;
        double x2 = x0 - 1.0 + 2.0 * G2, y2 = y0 - 1.0 + 2.0 * G2;
        double n0 = corner(p(i + p(j)) % 12, x0, y0, 0.0, 0.5);
        double n1 = corner(p(i + i1 + p(j + j1)) % 12, x1, y1, 0.0, 0.5);
        double n2 = corner(p(i + 1 + p(j + 1)) % 12, x2, y2, 0.0, 0.5);
        return 70.0 * (n0 + n1 + n2);
    }

    float simplex(double x, double y, double z) {
        double xin = x + dx, yin = y + dy, zin = z + dz, s = (xin + yin + zin) * F3;
        int i = floor(xin + s), j = floor(yin + s), k = floor(zin + s);
        double t = (i + j + k) * G3, x0 = xin - (i - t), y0 = yin - (j - t), z0 = zin - (k - t);
        int i1=0, j1=0, k1=0, i2=0, j2=0, k2=0;
        if (x0 >= y0) {
            if (y0 >= z0) { i1=1; i2=1; j2=1; }
            else if (x0 >= z0) { i1=1; i2=1; k2=1; }
            else { k1=1; i2=1; k2=1; }
        } else if (y0 < z0) { k1=1; j2=1; k2=1; }
        else if (x0 < z0) { j1=1; j2=1; k2=1; }
        else { j1=1; i2=1; j2=1; }
        double x1=x0-i1+G3, y1=y0-j1+G3, z1=z0-k1+G3;
        double x2=x0-i2+F3, y2=y0-j2+F3, z2=z0-k2+F3;
        double x3=x0-1.0+0.5, y3=y0-1.0+0.5, z3=z0-1.0+0.5;
        double n0=corner(p(i+p(j+p(k)))%12,x0,y0,z0,0.6);
        double n1=corner(p(i+i1+p(j+j1+p(k+k1)))%12,x1,y1,z1,0.6);
        double n2=corner(p(i+i2+p(j+j2+p(k+k2)))%12,x2,y2,z2,0.6);
        double n3=corner(p(i+1+p(j+1+p(k+1)))%12,x3,y3,z3,0.6);
        return (float) (32.0 * (n0+n1+n2+n3));
    }

    private static double corner(int g, double x, double y, double z, double base) {
        double t = base - x*x - y*y - z*z;
        if (t < 0) return 0;
        t *= t;
        return t*t*(GX[g]*x + GY[g]*y + GZ[g]*z);
    }
    private static float dot(int hash, float x, float y, float z, boolean volume) {
        int g = hash & 15;
        return volume ? (GX[g]*x+GZ[g]*z)+GY[g]*y : (GX[g]*x+GY[g]*y)+GZ[g]*z;
    }
    private static float smooth(float a) { return a*a*a*(a*(a*6f-15f)+10f); }
    private static float lerp(float a, float base, float end) { return base + a*(end-base); }
}
