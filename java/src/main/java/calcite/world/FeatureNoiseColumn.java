package calcite.world;

/** Native unsmeared Stack.eval_col_y and eval_col_y_f32. A provider
 * owns one immutable layer snapshot; caller-owned scratch holds the rows.
 * Do not use volume rounding or move the f32 coordinate conversions. */
final class FeatureNoiseColumn {
    private static final float[] GX={1,-1,1,-1,1,-1,1,-1,0,0,0,0,1,0,-1,0};
    private static final float[] GY={1,1,-1,-1,0,0,0,0,1,-1,1,-1,1,-1,1,-1};
    private static final float[] GZ={0,0,0,0,1,1,-1,-1,1,1,-1,-1,0,1,0,-1};
    private final TerrainNoise normal;
    private volatile NativeNoiseLayers.Layer[] layers;
    FeatureNoiseColumn(TerrainNoise normal){this.normal=normal;}
    private NativeNoiseLayers.Layer[] layers(){
        var ready=layers;
        if(ready==null){
            ready=normal.nativeLayers().toArray(NativeNoiseLayers.Layer[]::new);
            for(var l:ready)if(l.simplex()||l.fudge()!=0)throw new IllegalArgumentException("expected ordinary normal feature noise");
            layers=ready;
        }
        return ready;
    }
    void read(int x,int y0,int dy,int z,float scale,boolean f32,int n,float[] out){
        if(n<1||n>32||out.length<n)throw new IllegalArgumentException("feature noise column length");
        java.util.Arrays.fill(out,0,n,0f);
        readColumn(x,y0,dy,z,scale,f32,n,out,0);
    }
    /** Native eval_vol_unmasked: unsmeared X/Y/Z gradients and Z/X/Y volume layout. */
    void box(int x0,int y0,int z0,int nx,int ny,int nz,float[] out){
        long size=(long)nx*ny*nz;
        if(nx<1||ny<1||nz<1||nx>64||ny>64||nz>64||size>98304||out.length!=size)
            throw new IllegalArgumentException("feature noise volume length");
        java.util.Arrays.fill(out,0f);
        for(int z=0;z<nz;z++)for(int x=0;x<nx;x++)
            readColumn(x0+x,y0,1,z0+z,1f,false,ny,out,(z*nx+x)*ny);
    }
    private void readColumn(int x,int y0,int dy,int z,float scale,boolean f32,int n,float[] out,int at){
        double xs=f32?(double)((float)x*scale):x*(double)scale;
        double zs=f32?(double)((float)z*scale):z*(double)scale;
        for(var l:layers()){
            double frequency=l.frequency(),px=NoiseLattice.wrap(xs*frequency)+l.x(),pz=NoiseLattice.wrap(zs*frequency)+l.z();
            int fx=(int)Math.floor(px),fz=(int)Math.floor(pz);
            float rx=(float)(px-fx),rz=(float)(pz-fz),rx1=rx-1f,rz1=rz-1f,ax=smooth(rx),az=smooth(rz);
            byte[] perms=l.permutation();
            int x0=p(perms,fx),x1=p(perms,fx+1),lastFy=0;
            boolean haveFy=false;
            float x000=0f,x100=0f,x010=0f,x110=0f,x001=0f,x101=0f,x011=0f,x111=0f;
            float y000=0f,y100=0f,y010=0f,y110=0f,y001=0f,y101=0f,y011=0f,y111=0f;
            float z000=0f,z100=0f,z010=0f,z110=0f,z001=0f,z101=0f,z011=0f,z111=0f;
            for(int i=0;i<n;i++){
                int coordinate=y0+i*dy;
                double ys=f32?(double)((float)coordinate*scale):coordinate*(double)scale;
                double py=NoiseLattice.wrap(ys*frequency)+l.y();
                int fy=(int)Math.floor(py);float ry=(float)(py-fy),ry1=ry-1f;
                if(!haveFy||fy!=lastFy){
                    haveFy=true;lastFy=fy;
                    int xy00=p(perms,x0+fy),xy01=p(perms,x0+fy+1),xy10=p(perms,x1+fy),xy11=p(perms,x1+fy+1);
                    int h000=p(perms,xy00+fz)&15;
                    int h100=p(perms,xy10+fz)&15;
                    int h010=p(perms,xy01+fz)&15;
                    int h110=p(perms,xy11+fz)&15;
                    int h001=p(perms,xy00+fz+1)&15;
                    int h101=p(perms,xy10+fz+1)&15;
                    int h011=p(perms,xy01+fz+1)&15;
                    int h111=p(perms,xy11+fz+1)&15;
                    x000=GX[h000]*rx;y000=GY[h000];z000=GZ[h000]*rz;
                    x100=GX[h100]*rx1;y100=GY[h100];z100=GZ[h100]*rz;
                    x010=GX[h010]*rx;y010=GY[h010];z010=GZ[h010]*rz;
                    x110=GX[h110]*rx1;y110=GY[h110];z110=GZ[h110]*rz;
                    x001=GX[h001]*rx;y001=GY[h001];z001=GZ[h001]*rz1;
                    x101=GX[h101]*rx1;y101=GY[h101];z101=GZ[h101]*rz1;
                    x011=GX[h011]*rx;y011=GY[h011];z011=GZ[h011]*rz1;
                    x111=GX[h111]*rx1;y111=GY[h111];z111=GZ[h111]*rz1;
                }
                float ay=smooth(ry);
                float v000=(x000+y000*ry)+z000;
                float v100=(x100+y100*ry)+z100;
                float v010=(x010+y010*ry1)+z010;
                float v110=(x110+y110*ry1)+z110;
                float v001=(x001+y001*ry)+z001;
                float v101=(x101+y101*ry)+z101;
                float v011=(x011+y011*ry1)+z011;
                float v111=(x111+y111*ry1)+z111;
                float first=lerp(ay,lerp(ax,v000,v100),lerp(ax,v010,v110));
                float last=lerp(ay,lerp(ax,v001,v101),lerp(ax,v011,v111));
                out[at+i]+=l.amp()*lerp(az,first,last);
            }
        }
    }
    private static int p(byte[] a,int i){return a[i&255]&255;}
    private static float smooth(float a){return a*a*a*(a*(a*6f-15f)+10f);}
    private static float lerp(float a,float b,float c){return b+a*(c-b);}
}
