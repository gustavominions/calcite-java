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

    public int biome(QuartSource source,int x,int y,int z) {
        Quart q=corner(x,y,z);
        return source.biome(q.x,q.y,q.z);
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
