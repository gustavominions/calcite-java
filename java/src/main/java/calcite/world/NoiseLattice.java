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

    // Only the sampling owner holds scratch, never the lattice.
    // An owner allocates one scratch per lattice; switching between layers
    // does not overwrite another layer, and no output sample is retained.
    static final class LastCell {
        private final NoiseLattice lattice;
        private int x,y,z,gradients;
        private boolean known;
        LastCell(NoiseLattice lattice){this.lattice=lattice;}
        void clear(){known=false;}
        float perlin(double x,double y,double z,boolean smeared,double fudge,boolean volume){
            return lattice.perlinLast(x,y,z,smeared,fudge,volume,this);
        }
    }

    private float perlinLast(double x,double y,double z,boolean smeared,double fudge,boolean volume,LastCell last) {
        // Keep scalar wrap, floor, fractions and smear exactly as the original.
        double px=wrap(x)+dx,py=wrap(y)+dy,pz=wrap(z)+dz;
        int fx=floor(px),fy=floor(py),fz=floor(pz);
        float rx=(float)(px-fx),rz=(float)(pz-fz);
        double yr=py-fy;
        float smoothY=(float)yr;
        if(smeared){
            double limit=y>=0.0&&y<yr?y:yr;
            yr-=(double)floor(limit/fudge+(double)1.0e-7f)*fudge;
        }
        return sampleLast(fx,fy,fz,rx,(float)yr,rz,smoothY,volume,last);
    }

    private float sampleLast(int x,int y,int z,float rx,float ry,float rz,float smoothY,boolean volume,LastCell last) {
        int packed;
        if(last.known&&last.x==x&&last.y==y&&last.z==z)packed=last.gradients;
        else {
            int x0=p(x),x1=p(x+1),xy00=p(x0+y),xy01=p(x0+y+1);
            int xy10=p(x1+y),xy11=p(x1+y+1);
            packed=(p(xy00+z)&15)|((p(xy10+z)&15)<<4)|((p(xy01+z)&15)<<8)|((p(xy11+z)&15)<<12)
                    |((p(xy00+z+1)&15)<<16)|((p(xy10+z+1)&15)<<20)|((p(xy01+z+1)&15)<<24)|((p(xy11+z+1)&15)<<28);
            last.x=x;last.y=y;last.z=z;last.gradients=packed;last.known=true;
        }
        float rx1=rx-1.0f,ry1=ry-1.0f,rz1=rz-1.0f;
        float dx0=dot(packed,rx,ry,rz,volume);
        float dx1=dot(packed>>>4,rx1,ry,rz,volume);
        float dx2=dot(packed>>>8,rx,ry1,rz,volume);
        float dx3=dot(packed>>>12,rx1,ry1,rz,volume);
        float dx4=dot(packed>>>16,rx,ry,rz1,volume);
        float dx5=dot(packed>>>20,rx1,ry,rz1,volume);
        float dx6=dot(packed>>>24,rx,ry1,rz1,volume);
        float dx7=dot(packed>>>28,rx1,ry1,rz1,volume);
        float ax=smooth(rx),ay=smooth(smoothY),az=smooth(rz);
        return lerp(az,lerp(ay,lerp(ax,dx0,dx1),lerp(ax,dx2,dx3)),
                lerp(ay,lerp(ax,dx4,dx5),lerp(ax,dx6,dx7)));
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
