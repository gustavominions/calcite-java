package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Vanilla biome corner selection and conversion from a quart source to per-block sections. */
public final class BiomeZoom {
    public record Quart(int x,int y,int z) {}
    @FunctionalInterface public interface QuartSource { int biome(int quartX,int quartY,int quartZ); }
    private static final long MULTIPLIER=6364136223846793005L, INCREMENT=1442695040888963407L;
    private final long seed;

    private BiomeZoom(long obfuscatedSeed) { this.seed=obfuscatedSeed; }
    public static BiomeZoom forSeed(long worldSeed) { return new BiomeZoom(obfuscateSeed(worldSeed)); }
    public static BiomeZoom forObfuscatedSeed(long seed) { return new BiomeZoom(seed); }

    public static long obfuscateSeed(long worldSeed) {
        var bytes=ByteBuffer.allocate(Long.BYTES).order(ByteOrder.LITTLE_ENDIAN).putLong(worldSeed).array();
        try {
            return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(bytes)).order(ByteOrder.LITTLE_ENDIAN).getLong();
        } catch (NoSuchAlgorithmException e) { throw new AssertionError("JDK does not provide SHA-256",e); }
    }

    public Quart corner(int x,int y,int z) {
        int ax=x-2, ay=y-2, az=z-2, px=ax>>2, py=ay>>2, pz=az>>2;
        double fx=(ax&3)*0.25, fy=(ay&3)*0.25, fz=(az&3)*0.25;
        int best=0;
        double minimum=Double.POSITIVE_INFINITY;
        for(int i=0;i<8;i++) {
            int rx=(i>>2)&1, ry=(i>>1)&1, rz=i&1;
            int qx=px+rx, qy=py+ry, qz=pz+rz;
            long state=mix(seed,qx);
            state=mix(state,qy); state=mix(state,qz);
            state=mix(state,qx); state=mix(state,qy); state=mix(state,qz);
            double dx=fx-rx+fiddle(state);
            state=mix(state,seed);
            double dy=fy-ry+fiddle(state);
            state=mix(state,seed);
            double dz=fz-rz+fiddle(state);
            double distance=dx*dx+dy*dy+dz*dz;
            if(distance<minimum) { best=i; minimum=distance; }
        }
        return new Quart(px+((best>>2)&1),py+((best>>1)&1),pz+(best&1));
    }

    // Surface rules ask for block corners in the same column repeatedly and in
    // overlapping columns. Cache only seed jitter, not the biome or resolver state.
    final class ColumnCorners {
        private static final int SPAN=6, PLANE=SPAN*SPAN;
        private final int qx0,qy0,qz0,qyEnd;
        private final double[] jitter;
        private final boolean[] populated;

        ColumnCorners(int x0,int minY,int z0,int top) {
            qx0=(x0-2)>>2; qy0=(minY-2)>>2; qz0=(z0-2)>>2;
            qyEnd=((top-2)>>2)+1; // the surface sample may include top
            populated=new boolean[(qyEnd-qy0+1)*PLANE];
            jitter=new double[populated.length*3];
            choices=new byte[(qyEnd-qy0)*25][];
        }

        private final byte[][] choices;
        private final double[] squared=new double[96];

        // A quart cell contains 4^3 block positions. Reuse each axis's squared
        // displacement across the cell while retaining the original addition order.
        int cornerIndex(int x,int y,int z) {
            int ax=x-2, ay=y-2, az=z-2, px=ax>>2, py=ay>>2, pz=az>>2;
            int lx=px-qx0, lz=pz-qz0;
            if(lx<0||lx>=SPAN-1||lz<0||lz>=SPAN-1||py<qy0||py>=qyEnd)
                return -1;
            int base=(py-qy0)*PLANE+lz*SPAN+lx;
            int cell=((py-qy0)*5+lz)*5+lx;
            byte[] selected=choices[cell];
            if(selected==null) choices[cell]=selected=select(base,px,py,pz);
            int best=selected[((ay&3)<<4)|((az&3)<<2)|(ax&3)];
            return base+((best>>2)&1)+((best>>1)&1)*PLANE+(best&1)*SPAN;
        }

        private byte[] select(int base,int px,int py,int pz) {
            for(int i=0;i<8;i++) {
                int rx=(i>>2)&1,ry=(i>>1)&1,rz=i&1;
                int index=base+rx+ry*PLANE+rz*SPAN,at=index*3;
                if(!populated[index]) {
                    int qx=px+rx,qy=py+ry,qz=pz+rz;
                    long state=mix(seed,qx);
                    state=mix(state,qy);state=mix(state,qz);
                    state=mix(state,qx);state=mix(state,qy);state=mix(state,qz);
                    jitter[at]=fiddle(state);
                    state=mix(state,seed);jitter[at+1]=fiddle(state);
                    state=mix(state,seed);jitter[at+2]=fiddle(state);
                    populated[index]=true;
                }
                for(int f=0;f<4;f++) {
                    double d=f*.25-rx+jitter[at];squared[i*12+f]=d*d;
                    d=f*.25-ry+jitter[at+1];squared[i*12+4+f]=d*d;
                    d=f*.25-rz+jitter[at+2];squared[i*12+8+f]=d*d;
                }
            }
            byte[] result=new byte[64];
            for(int y=0;y<4;y++) for(int z=0;z<4;z++) for(int x=0;x<4;x++) {
                int best=0;double minimum=Double.POSITIVE_INFINITY;
                for(int i=0;i<8;i++) {
                    int at=i*12;
                    double distance=squared[at+x]+squared[at+4+y]+squared[at+8+z];
                    if(distance<minimum) {best=i;minimum=distance;}
                }
                result[(y<<4)|(z<<2)|x]=(byte)best;
            }
            return result;
        }

        int quartX(int index) { return qx0+index%SPAN; }
        int quartY(int index) { return qy0+index/PLANE; }
        int quartZ(int index) { return qz0+(index%PLANE)/SPAN; }
        int cacheIndex(int index,int clampedY,int lowY) { return (clampedY-lowY)*PLANE+index%PLANE; }
        int cacheIndex(int x,int y,int z,int lowY,int highY) {
            int dx=x-qx0,dz=z-qz0;
            return dx<0||dx>=SPAN||dz<0||dz>=SPAN||y<lowY||y>highY
                    ?-1:(y-lowY)*PLANE+dz*SPAN+dx;
        }

        Quart corner(int x,int y,int z) {
            int index=cornerIndex(x,y,z);
            return index<0?BiomeZoom.this.corner(x,y,z):new Quart(quartX(index),quartY(index),quartZ(index));
        }
    }

    /** The supplied nine chunk IDs are uniform across all their quart coordinates. */
    final class HorizontalColumn {
        private static final int SPAN=6, PLANE=SPAN*SPAN;
        private final int qx0,qz0,middle;
        private final int[] active=new int[256], fixed=new int[256], baseXZ=new int[256];
        private final int[] ids=new int[PLANE];
        private final double[] jitter;
        private final long used;
        private int count,firstY=Integer.MIN_VALUE;

        HorizontalColumn(int x0,int z0,int[] columns) {
            middle=columns[4];
            qx0=(x0-2)>>2;qz0=(z0-2)>>2;
            int cx=x0>>4,cz=z0>>4;
            for(int z=0;z<SPAN;z++)for(int x=0;x<SPAN;x++)
                ids[z*SPAN+x]=columns[(((qz0+z)>>2)-cz+1)*3+((qx0+x)>>2)-cx+1];
            long anyMixed=0;
            long neighborhood=1L|2L|(1L<<SPAN)|(1L<<(SPAN+1));
            for(int i=0;i<256;i++){
                int q=((i>>4)+2)/4*SPAN+((i&15)+2)/4,v=ids[q];
                boolean same=v==ids[q+1]&&v==ids[q+SPAN]&&v==ids[q+SPAN+1];
                if(same&&v==middle)continue;
                active[count]=i;fixed[count]=same?v:-1;baseXZ[count++]=q;
                if(!same)anyMixed|=neighborhood<<q;
            }
            used=anyMixed;
            jitter=used==0?null:new double[2*PLANE*3];
        }

        /** Keep both adjacent planes contiguous for the inner corner loop. */
        private void prepare(int qy){
            if(jitter==null||firstY==qy)return;
            if(firstY+1==qy)System.arraycopy(jitter,PLANE*3,jitter,0,PLANE*3);
            else writePlane(qy,0);
            writePlane(qy+1,PLANE*3);
            firstY=qy;
        }

        private void writePlane(int qy,int offset) {
            for(long remaining=used;remaining!=0;remaining&=remaining-1){
                int i=Long.numberOfTrailingZeros(remaining),qx=qx0+i%SPAN,qz=qz0+i/SPAN;
                long state=mix(seed,qx);
                state=mix(state,qy);state=mix(state,qz);
                state=mix(state,qx);state=mix(state,qy);state=mix(state,qz);
                int at=offset+i*3;
                jitter[at]=fiddle(state);
                state=mix(state,seed);jitter[at+1]=fiddle(state);
                state=mix(state,seed);jitter[at+2]=fiddle(state);
            }
        }

        void fillSection(int y0,RuntimePalette dest) {
            // Keep the full loop's Y/Z/X order on all writes. Unvisited cells already
            // hold the first palette entry, including across a local-to-global resize.
            if(count==0)return;
            for(int y=0;y<16;y++){
                int ay=y0+y-2;
                prepare(ay>>2);
                double fy=(ay&3)*0.25;
                for(int i=0;i<count;i++){
                    int cell=active[i],biome=fixed[i];
                    if(biome<0){
                        int q=baseXZ[i],best=q;
                        double fx=(((cell&15)+2)&3)*0.25,fz=(((cell>>4)+2)&3)*0.25;
                        double minimum=Double.POSITIVE_INFINITY;
                        for(int corner=0;corner<8;corner++){
                            int rx=(corner>>2)&1,ry=(corner>>1)&1,rz=corner&1;
                            int col=q+rx+rz*SPAN;
                            int at=(col+ry*PLANE)*3;
                            double dx=fx-rx+jitter[at],dy2=fy-ry+jitter[at+1],dz=fz-rz+jitter[at+2];
                            double distance=dx*dx+dy2*dy2+dz*dz;
                            if(distance<minimum){best=col;minimum=distance;}
                        }
                        biome=ids[best];
                    }
                    if(biome!=middle)dest.set((y<<8)|cell,biome);
                }
            }
        }
    }

    public int biome(QuartSource source,int x,int y,int z) {
        Quart q=corner(x,y,z);
        return source.biome(q.x,q.y,q.z);
    }

    /**
     * Fills a fresh palette from a stable quart lookup. Every block in a 16-aligned section can
     * reach only six consecutive quart coordinates on each axis. Keep the vanilla corner
     * order, floating point expression order and strict tie rule, but reuse corner jitter.
     */
    void fillSection(QuartSource source, int x0, int y0, int z0, RuntimePalette destination) {
        final int span = 6, plane = span * span;
        int minX = (x0 - 2) >> 2, minY = (y0 - 2) >> 2, minZ = (z0 - 2) >> 2;
        int[] values = new int[span * plane];
        int first = source.biome(minX, minY, minZ);
        boolean uniform = true;
        for (int y = 0; y < span; y++) for (int z = 0; z < span; z++) for (int x = 0; x < span; x++) {
            int index = y * plane + z * span + x;
            int value = index == 0 ? first : source.biome(minX + x, minY + y, minZ + z);
            values[index] = value;
            uniform &= value == first;
        }
        if (uniform) {
            // When the seeded value differs, retain it as the unused first wire entry.
            if (destination.get(0) != first)
                for (int i = 0; i < destination.entries(); i++) destination.set(i, first);
            return;
        }

        double[] jitter = new double[values.length * 3];
        for (int y = 0; y < span; y++) for (int z = 0; z < span; z++) for (int x = 0; x < span; x++) {
            int qx = minX + x, qy = minY + y, qz = minZ + z;
            long state = mix(seed, qx);
            state = mix(state, qy); state = mix(state, qz);
            state = mix(state, qx); state = mix(state, qy); state = mix(state, qz);
            int at = (y * plane + z * span + x) * 3;
            jitter[at] = fiddle(state);
            state = mix(state, seed);
            jitter[at + 1] = fiddle(state);
            state = mix(state, seed);
            jitter[at + 2] = fiddle(state);
        }

        // A mixed section still contains many uniform eight-corner cells.
        // Skip geometric selection only where all eight outcomes are identical.
        boolean[] same = new boolean[values.length];
        for (int y = 0; y < span-1; y++) for (int z = 0; z < span-1; z++) for (int x = 0; x < span-1; x++) {
            int p = y*plane+z*span+x, v = values[p];
            same[p] = v==values[p+1] && v==values[p+span] && v==values[p+span+1]
                    && v==values[p+plane] && v==values[p+plane+1]
                    && v==values[p+plane+span] && v==values[p+plane+span+1];
        }
        for (int y = 0, cell = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++, cell++) {
            int base = ((y + 2) >> 2) * plane + ((z + 2) >> 2) * span + ((x + 2) >> 2);
            if (same[base]) {
                destination.set(cell, values[base]);
                continue;
            }
            double fx = ((x + 2) & 3) * 0.25, fy = ((y + 2) & 3) * 0.25, fz = ((z + 2) & 3) * 0.25;
            int best = base;
            double minimum = Double.POSITIVE_INFINITY;
            for (int corner = 0; corner < 8; corner++) {
                int rx = (corner >> 2) & 1, ry = (corner >> 1) & 1, rz = corner & 1;
                int index = base + rx + ry * plane + rz * span;
                int at = index * 3;
                double dx = fx - rx + jitter[at], dy = fy - ry + jitter[at + 1], dz = fz - rz + jitter[at + 2];
                double distance = dx * dx + dy * dy + dz * dz;
                if (distance < minimum) { best = index; minimum = distance; }
            }
            destination.set(cell, values[best]);
        }
    }

    public List<RuntimePalette> upscale(QuartSource source,ChunkPos chunk,int minY,int sections,int biomeCount) {
        Objects.requireNonNull(source,"source");
        if ((minY&15)!=0 || minY < -2032 || sections<1 || sections>254 || minY+sections*16>2032)
            throw new IllegalArgumentException("invalid chunk vertical range");
        var result=new ArrayList<RuntimePalette>(sections);
        for(int section=0;section<sections;section++) {
            int x0=chunk.x()*16, y0=minY+section*16, z0=chunk.z()*16;
            int biome=biome(source,x0,y0,z0);
            var palette=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomeCount,biome);
            for(int y=0;y<16;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++)
                palette.set(x,y,z,biome(source,x0+x,y0+y,z0+z));
            result.add(palette);
        }
        return List.copyOf(result);
    }

    private static long mix(long state,long delta) { return state*(state*MULTIPLIER+INCREMENT)+delta; }
    private static double fiddle(long state) { return (((state>>24)&1023)*(1.0/1024.0)-0.5)*0.9; }
}
