package calcite.world;

final class DensityBlended implements DirectDensitySlice.Sampler {
    record Parameters(double xzScale, double yScale, double xzFactor, double yFactor, double smear) {
        Parameters {
            checkScale(xzScale, 0.001, 1000.0);
            checkScale(yScale, 0.001, 1000.0);
            checkScale(xzFactor, 0.001, 1000.0);
            checkScale(yFactor, 0.001, 1000.0);
            checkScale(smear, 1.0, 8.0);
        }

        private static void checkScale(double value, double min, double max) {
            if (!(value >= min && value <= max)) throw new IllegalArgumentException("blended noise scale outside codec range");
        }
    }

    private static final boolean NATIVE_VOLUME=Boolean.getBoolean("calcite.referenceNativeBlendedVolume");
    static boolean nativeVolumeEnabled(){return NATIVE_VOLUME;}
    private final TerrainNoise lower, upper, center;
    private final double xz, ys, centerX, centerY;

    DensityBlended(WorldgenRandomBits random, Parameters p) {
        xz = 684.412 * p.xzScale();
        ys = 684.412 * p.yScale();
        double spread = ys * p.smear();
        centerX = xz / p.xzFactor();
        centerY = ys / p.yFactor();
        lower = TerrainNoise.fbm(random, -15, spread, 0.99998474f);
        upper = TerrainNoise.fbm(random, -15, spread, 0.99998474f);
        center = TerrainNoise.fbm(random, -7, spread / p.yFactor(), 12.75);
    }

    record Parts(TerrainNoise lower,TerrainNoise upper,TerrainNoise center,double xz,double ys,double centerX,double centerY){}
    Parts nativeParts(){return new Parts(lower,upper,center,xz,ys,centerX,centerY);}

    void nativeNoiseLayers(NativeNoiseLayers.Inventory out) {
        out.use(lower,xz,ys);out.use(upper,xz,ys);out.use(center,centerX,centerY);
    }

    TerrainNoise.Range range() { return lower.range(); }

    @Override public float sample(int x, int y, int z) { return evaluate(x, y, z, false); }

    @Override public float inVolume(int x, int y, int z) { return evaluate(x, y, z, true); }

    private float evaluate(int x, int y, int z, boolean volume) {
        float central = read(center, x, y, z, centerX, centerY, volume);
        float alpha = Math.clamp(central + 0.5f, 0f, 1f);
        if (alpha == 0f) return read(lower, x, y, z, xz, ys, volume);
        if (alpha == 1f) return read(upper, x, y, z, xz, ys, volume);
        float a = read(lower, x, y, z, xz, ys, volume);
        float b = read(upper, x, y, z, xz, ys, volume);
        return a + alpha * (b - a);
    }

    /** Native compile_blended lowers to center/clamp and Lerp's
     * two masked volume branches. The exact local volume is owned by
     * its caller, never cached on the shared immutable noise object. */
    final class VolumeLoan {
        private final TerrainNoise.Volume v;
        private float[] values;
        VolumeLoan(TerrainNoise.Volume v){
            if(!TerrainNoise.nativeVolumeEligible(v))throw new IllegalArgumentException("outside native blended volume");
            this.v=v;
        }
        boolean contains(int x,int y,int z){return at(x,y,z)>=0;}
        private int at(int x,int y,int z){
            long a=(long)x-v.x(),b=(long)y-v.y(),c=(long)z-v.z();
            if(a<0||b<0||c<0||a%v.stepX()!=0||b%v.stepY()!=0||c%v.stepZ()!=0)return -1;
            a/=v.stepX();b/=v.stepY();c/=v.stepZ();
            return a>=v.width()||b>=v.height()||c>=v.depth()?-1:(int)((a*v.depth()+c)*v.height()+b);
        }
        float get(int x,int y,int z){
            int at=at(x,y,z);if(at<0)throw new IllegalArgumentException("outside blended volume loan");
            if(values==null)values=fill(v);return values[at];
        }
    }

    float[] fill(TerrainNoise.Volume v){
        if(!TerrainNoise.nativeVolumeEligible(v))throw new IllegalArgumentException("outside native blended volume");
        int n=v.size();float[] alpha=new float[n],a=new float[n],b=new float[n];
        byte[] lowerMask=new byte[n],upperMask=new byte[n];
        var scratch=new NoiseLattice.VolumeScratch();
        center.addNativeVolume(v,centerX,centerY,1f,alpha,null,scratch);
        boolean first=false,second=false;
        for(int i=0;i<n;i++){
            float t=Math.clamp(alpha[i]+.5f,0f,1f);alpha[i]=t;
            if(t!=1f){lowerMask[i]=1;first=true;}
            if(t!=0f){upperMask[i]=1;second=true;}
        }
        if(first)lower.addNativeVolume(v,xz,ys,1f,a,lowerMask,scratch);
        if(second)upper.addNativeVolume(v,xz,ys,1f,b,upperMask,scratch);
        // Reuse output alpha only after every masked source has completed.
        for(int i=0;i<n;i++)alpha[i]=alpha[i]==0f?a[i]:alpha[i]==1f?b[i]:a[i]+alpha[i]*(b[i]-a[i]);
        return alpha;
    }

    private static float read(TerrainNoise noise, int x, int y, int z, double xz, double ys, boolean volume) {
        return volume ? noise.volumePoint(x, y, z, xz, ys, 1f) : noise.sample(x * xz, y * ys, z * xz);
    }
}
