package calcite.world;

import java.util.List;
import calcite.world.FeatureRegion.Pos;

/** Native caves_fast.geode_classify_box_direct and geode_pack_active.
 * Pure geometry; no provider, protected-block, crack, RNG or world reads. */
final class GeodeVolume {
    record Active(int[] ranks,byte[] kinds,double[] offsets) {}
    record Classified(byte[] kinds,int count,int iz0,int iz1,int iy0,int iy1,int ix0,int ix1) {}
    record Plan(GeodeDecoration.Bounds bounds,Active active) {}
    private static final Active EMPTY=new Active(new int[0],new byte[0],new double[0]);

    private GeodeVolume(){}

    static Plan plan(Pos origin,int lo,int hi,GeodeDecoration.Bounds bounds,List<Pos> points,List<Integer> offsets,
                     TerrainNoise noise,double multiplier,double outer,double middle,double inner,double fill) {
        if(bounds==null)bounds=new GeodeDecoration.Bounds(lo,lo,lo,hi,hi,hi);
        int nx=bounds.x1()-bounds.x0()+1,ny=bounds.y1()-bounds.y0()+1,nz=bounds.z1()-bounds.z0()+1;
        if(nx<=0||ny<=0||nz<=0)return new Plan(bounds,EMPTY);
        long total=(long)nx*ny*nz;
        if(nx>64||ny>64||nz>64||total>98304||points.isEmpty()||points.size()>16
                ||!Float.isFinite(noise.range().min())||!Float.isFinite(noise.range().max()))return null;
        int x0=origin.x()+bounds.x0(),y0=origin.y()+bounds.y0(),z0=origin.z()+bounds.z0();
        var volume=new float[(int)total];
        new FeatureNoiseColumn(noise).box(x0,y0,z0,nx,ny,nz,volume);
        var classified=classify(x0,y0,z0,nx,ny,nz,points,offsets,volume,multiplier,outer,middle,inner,fill);
        return new Plan(bounds,pack(nx,ny,classified,volume,multiplier));
    }

    static Classified classify(int x0,int y0,int z0,int nx,int ny,int nz,List<Pos> points,List<Integer> offsets,
                               float[] noise,double multiplier,double outer,double middle,double inner,double fill){
        int n=points.size(),plane=nx*ny;
        var kind=new byte[noise.length];
        float maxNoise=0f;
        for(float v:noise)maxNoise=Math.max(maxNoise,Math.abs(v));
        double noffMax=(double)maxNoise*Math.abs(multiplier)*1.0001+1e-9;
        double gap=outer-n*noffMax,ratio=n/gap;
        double coarse=gap>1e-9?ratio*ratio:1e300;
        int radius=gap>1e-9?(int)Math.min(100000,Math.sqrt(coarse))+2:100000;

        int[] px=new int[n],py=new int[n],pz=new int[n],off=new int[n];
        int minX=Integer.MAX_VALUE,minY=minX,minZ=minX,maxX=Integer.MIN_VALUE,maxY=maxX,maxZ=maxX;
        for(int p=0;p<n;p++){
            var at=points.get(p);
            px[p]=at.x();py[p]=at.y();pz[p]=at.z();off[p]=offsets.get(p);
            minX=Math.min(minX,px[p]);maxX=Math.max(maxX,px[p]);
            minY=Math.min(minY,py[p]);maxY=Math.max(maxY,py[p]);
            minZ=Math.min(minZ,pz[p]);maxZ=Math.max(maxZ,pz[p]);
        }
        int ix0=Math.max(0,minX-radius-x0),ix1=Math.min(nx-1,maxX+radius-x0);
        int iy0=Math.max(0,minY-radius-y0),iy1=Math.min(ny-1,maxY+radius-y0);
        int iz0=Math.max(0,minZ-radius-z0),iz1=Math.min(nz-1,maxZ+radius-z0);
        double[] dz2=new double[n],xz2=new double[n],d2=new double[n];
        int count=0,hitZ0=nz,hitZ1=-1,hitY0=ny,hitY1=-1,hitX0=nx,hitX1=-1;
        for(int iz=iz0;iz<=iz1;iz++){
            double minZ2=1e300;
            for(int p=0;p<n;p++){
                double dz=z0+iz-pz[p];
                double v=dz*dz+off[p];dz2[p]=v;
                if(v<minZ2)minZ2=v;
            }
            if(minZ2>coarse)continue;
            for(int ix=ix0;ix<=ix1;ix++){
                double minXZ2=1e300;
                for(int p=0;p<n;p++){
                    double dx=x0+ix-px[p];
                    double v=dx*dx+dz2[p];xz2[p]=v;
                    if(v<minXZ2)minXZ2=v;
                }
                if(minXZ2>coarse)continue;
                int base=iz*plane+ix*ny;
                for(int iy=iy0;iy<=iy1;iy++){
                    double minD2=1e300;
                    for(int p=0;p<n;p++){
                        double dy=y0+iy-py[p];
                        double v=dy*dy+xz2[p];d2[p]=v;
                        if(v<minD2)minD2=v;
                    }
                    if(minD2>coarse)continue;
                    double noisy=(double)noise[base+iy]*multiplier,shell=0;
                    for(int p=0;p<n;p++)shell+=1/Math.sqrt(d2[p])+noisy;
                    if(shell<outer)continue;
                    kind[base+iy]=(byte)(shell>=fill?1:shell>=inner?3:shell>=middle?4:5);
                    count++;
                    hitY0=Math.min(hitY0,iy);hitY1=Math.max(hitY1,iy);
                    hitX0=Math.min(hitX0,ix);hitX1=Math.max(hitX1,ix);
                    hitZ0=Math.min(hitZ0,iz);hitZ1=Math.max(hitZ1,iz);
                }
            }
        }
        return new Classified(kind,count,hitZ0,hitZ1,hitY0,hitY1,hitX0,hitX1);
    }

    /** Classification is in Z/X/Y columns; mutation order remains Z/Y/X. */
    static Active pack(int nx,int ny,Classified c,float[] noise,double multiplier){
        if(c.count==0)return EMPTY;
        int[] ranks=new int[c.count];byte[] kinds=new byte[c.count];double[] offsets=new double[c.count];
        int i=0;
        for(int iz=c.iz0;iz<=c.iz1;iz++)for(int iy=c.iy0;iy<=c.iy1;iy++)for(int ix=c.ix0;ix<=c.ix1;ix++){
            int at=(iz*nx+ix)*ny+iy;
            byte k=c.kinds[at];
            if(k==0)continue;
            ranks[i]=(iz*ny+iy)*nx+ix;
            kinds[i]=k;offsets[i]=(double)noise[at]*multiplier;
            i++;
        }
        return new Active(ranks,kinds,offsets);
    }
}
