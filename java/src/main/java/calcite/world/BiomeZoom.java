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

    /** Native CachedChunkBiomes.upscale_chunk_scratch for already-retained
     * immutable quart palettes. Do NOT use for stateful public QuartSource
     * callbacks: those must preserve the original per-block lookup order. */
    List<RuntimePalette> upscaleRetained(QuartSource source,ChunkPos chunk,int minY,int sections,int biomeCount,
                                        java.util.function.IntUnaryOperator firstBySection){
        if((minY&15)!=0||minY< -2032||sections<1||sections>254||minY+sections*16>2032)
            throw new IllegalArgumentException("invalid chunk vertical range");
        int bx=chunk.x()<<4,bz=chunk.z()<<4;
        if(bx<Integer.MIN_VALUE+64||bx>Integer.MAX_VALUE-64||bz<Integer.MIN_VALUE+64||bz>Integer.MAX_VALUE-64)
            return upscale(source,chunk,minY,sections,biomeCount);
        int qx=(bx>>2)-1,qy=(minY>>2)-1,qz=(bz>>2)-1,ys=4*sections+2;
        int first=firstBySection.applyAsInt(0),length=36*ys;
        int[] grid=null;
        for(int x=0;x<6;x++)for(int z=0;z<6;z++)for(int y=0;y<ys;y++){
            int value=source.biome(qx+x,qy+y,qz+z),i=(x*6+z)*ys+y;
            // Native chunk-wide uniform fast path; do not allocate a lattice
            // until the first unequal retained quart actually appears.
            if(grid==null&&value!=first){grid=new int[length];java.util.Arrays.fill(grid,0,i,first);}
            if(grid!=null)grid[i]=value;
        }
        var result=new ArrayList<RuntimePalette>(sections);
        if(grid==null){
            for(int s=0;s<sections;s++)result.add(new RuntimePalette(RuntimePalette.Kind.BIOMES,biomeCount,first));
            return List.copyOf(result);
        }
        RetainedSection mixed=null;
        int[] values=null;
        for(int s=0;s<sections;s++){
            int y0=s*4,initial=firstBySection.applyAsInt(s);
            boolean uniform=true;
            for(int col=0;col<36&&uniform;col++)for(int y=0;y<6;y++)if(grid[col*ys+y0+y]!=initial){uniform=false;break;}
            if(uniform){result.add(new RuntimePalette(RuntimePalette.Kind.BIOMES,biomeCount,initial));continue;}
            if(mixed==null){mixed=new RetainedSection(qx,qy,qz);values=new int[4096];}
            mixed.fill(grid,ys,s,values);
            result.add(RuntimePalette.generatedBiomes(biomeCount,initial,values));
        }
        return List.copyOf(result);
    }

    /** A native mixed section visits 5³ cells, fills equal-corner rectangles
     * directly, and evaluates each of the 6³ corner jitters only on demand.
     * Keep exact f64 square/add order and first-corner tie-breaking. */
    private final class RetainedSection{
        private static final int STRIDE=24;
        final int baseX,baseY,baseZ;
        final double[] squares=new double[216*STRIDE];
        final boolean[] ready=new boolean[216];
        final int[] pointers=new int[8],ids=new int[8];
        int previous=-2;
        RetainedSection(int x,int y,int z){baseX=x;baseY=y;baseZ=z;}
        private void begin(int s){
            if(s==previous+1){
                for(int col=0;col<36;col++){
                    int p=col*6;
                    ready[p]=ready[p+4];ready[p+1]=ready[p+5];
                    if(ready[p])System.arraycopy(squares,(p+4)*STRIDE,squares,p*STRIDE,STRIDE);
                    if(ready[p+1])System.arraycopy(squares,(p+5)*STRIDE,squares,(p+1)*STRIDE,STRIDE);
                    java.util.Arrays.fill(ready,p+2,p+6,false);
                }
            }else java.util.Arrays.fill(ready,false);
            previous=s;
        }
        private void axis(int at,double jitter){
            for(int i=0;i<4;i++){
                double f=i*.25,low=f+jitter,high=(f-1.0)+jitter;
                squares[at+i]=low*low;squares[at+4+i]=high*high;
            }
        }
        private int corner(int x,int y,int z,int s){
            int i=(x*6+z)*6+y,at=i*STRIDE;
            if(!ready[i]){
                long state=cornerState(baseX+x,baseY+4*s+y,baseZ+z);
                axis(at,fiddle(state));state=mix(state,seed);axis(at+8,fiddle(state));
                state=mix(state,seed);axis(at+16,fiddle(state));ready[i]=true;
            }
            return at;
        }
        void fill(int[] grid,int ys,int s,int[] out){
            begin(s);
            for(int qx=0;qx<5;qx++)for(int qz=0;qz<5;qz++)for(int qy=0;qy<5;qy++){
                int base=(qx*6+qz)*ys+4*s+qy;
                int b=grid[base],x0=Math.max(0,4*qx-2),x1=Math.min(16,4*qx+2),
                    z0=Math.max(0,4*qz-2),z1=Math.min(16,4*qz+2),y0=Math.max(0,4*qy-2),y1=Math.min(16,4*qy+2);
                boolean all=true;
                for(int k=0;k<8;k++){
                    ids[k]=grid[base+(k>>2)*6*ys+(k&1)*ys+((k>>1)&1)];all&=ids[k]==b;
                }
                if(all){
                    for(int y=y0;y<y1;y++)for(int z=z0;z<z1;z++){
                        int row=(y*16+z)*16;java.util.Arrays.fill(out,row+x0,row+x1,b);
                    }
                    continue;
                }
                for(int k=0;k<8;k++)pointers[k]=corner(qx+(k>>2),qy+((k>>1)&1),qz+(k&1),s);
                for(int y=y0;y<y1;y++)for(int z=z0;z<z1;z++)for(int x=x0;x<x1;x++){
                    int fx=(x+2)&3,fy=(y+2)&3,fz=(z+2)&3,best=0;double minimum=Double.POSITIVE_INFINITY;
                    for(int k=0;k<8;k++){
                        int p=pointers[k];double d=(squares[p+(k>>2)*4+fx]+squares[p+8+((k>>1)&1)*4+fy])
                                +squares[p+16+(k&1)*4+fz];
                        if(d<minimum){minimum=d;best=k;}
                    }
                    out[(y*16+z)*16+x]=ids[best];
                }
            }
        }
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
