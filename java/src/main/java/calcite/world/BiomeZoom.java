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
            long state=cornerState(qx,qy,qz);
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

    public int biome(QuartSource source,int x,int y,int z) {
        Quart q=corner(x,y,z);
        return source.biome(q.x,q.y,q.z);
    }

    public List<RuntimePalette> upscale(QuartSource source,ChunkPos chunk,int minY,int sections,int biomeCount) {
        Objects.requireNonNull(source,"source");
        if ((minY&15)!=0 || minY < -2032 || sections<1 || sections>254 || minY+sections*16>2032)
            throw new IllegalArgumentException("invalid chunk vertical range");
        var result=new ArrayList<RuntimePalette>(sections);
        int x0=chunk.x()<<4,z0=chunk.z()<<4;
        // At MIN_VALUE, subtracting two jumps between disconnected quart ranges.
        var grid=x0==Integer.MIN_VALUE || z0==Integer.MIN_VALUE ? null : new SectionDistances(x0,z0);
        for(int section=0;section<sections;section++) {
            int y0=minY+section*16;
            if(grid!=null) grid.prepare(y0,section!=0);
            int biome=biome(source,x0,y0,z0);
            var palette=new RuntimePalette(RuntimePalette.Kind.BIOMES,biomeCount,biome);
            for(int y=0;y<16;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++)
                palette.set(x,y,z,grid==null?biome(source,x0+x,y0+y,z0+z):grid.biome(source,x,y,z));
            result.add(palette);
        }
        return List.copyOf(result);
    }

    private long cornerState(int x,int y,int z) {
        long s=mix(seed,x);
        s=mix(s,y); s=mix(s,z); s=mix(s,x); s=mix(s,y);
        return mix(s,z);
    }

    // Six lattice coordinates per axis cover the five quart cells intersecting a section.
    private final class SectionDistances {
        private static final int SIDE=6, STRIDE=24;
        private final double[] squares=new double[SIDE*SIDE*SIDE*STRIDE];
        private final int baseX,baseZ;
        private int baseY;

        SectionDistances(int x,int z) { baseX=(x-2)>>2; baseZ=(z-2)>>2; }

        void prepare(int blockY,boolean reuse) {
            baseY=(blockY-2)>>2;
            for(int x=0;x<SIDE;x++) for(int z=0;z<SIDE;z++) {
                int col=(x*SIDE+z)*SIDE*STRIDE;
                if(reuse) System.arraycopy(squares,col+4*STRIDE,squares,col,2*STRIDE);
                for(int y=reuse?2:0;y<SIDE;y++) {
                    int ptr=col+y*STRIDE;
                    long state=cornerState(baseX+x,baseY+y,baseZ+z);
                    distances(ptr,fiddle(state));
                    state=mix(state,seed); distances(ptr+8,fiddle(state));
                    state=mix(state,seed); distances(ptr+16,fiddle(state));
                }
            }
        }

        void distances(int ptr,double jitter) {
            for(int i=0;i<4;i++) {
                double f=i*0.25, low=f+jitter, high=(f-1.0)+jitter;
                squares[ptr+i]=low*low; squares[ptr+4+i]=high*high;
            }
        }

        int biome(QuartSource source,int x,int y,int z) {
            int qx=(x+2)>>2,qy=(y+2)>>2,qz=(z+2)>>2;
            int col=((qx*SIDE+qz)*SIDE+qy)*STRIDE;
            int fx=(x+2)&3,fy=(y+2)&3,fz=(z+2)&3,best=0;
            double least=Double.POSITIVE_INFINITY;
            for(int k=0;k<8;k++) {
                int rx=k>>2,ry=(k>>1)&1,rz=k&1;
                int ptr=col+((rx*SIDE+rz)*SIDE+ry)*STRIDE;
                double d=(squares[ptr+rx*4+fx]+squares[ptr+8+ry*4+fy])+squares[ptr+16+rz*4+fz];
                if(d<least) { least=d; best=k; }
            }
            return source.biome(baseX+qx+(best>>2),baseY+qy+((best>>1)&1),baseZ+qz+(best&1));
        }
    }

    private static long mix(long state,long delta) { return state*(state*MULTIPLIER+INCREMENT)+delta; }
    private static double fiddle(long state) { return (((state>>24)&1023)*(1.0/1024.0)-0.5)*0.9; }
}
