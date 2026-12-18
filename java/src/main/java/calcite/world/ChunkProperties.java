package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Objects;

/** The versioned predicates checked by section counts and heightmaps from the vanilla data pack. */
public final class ChunkProperties {
    private static final int AIR=1, TICKING=2, FLUID=4, TICKING_FLUID=8;
    private final short[] states;
    private final int biomeCount, plainsBiome;

    private ChunkProperties(short[] states, int biomeCount, int plainsBiome) {
        this.states=states;
        this.biomeCount=biomeCount;
        this.plainsBiome=plainsBiome;
    }
    public static ChunkProperties vanilla26_4_1() { return Vanilla.INSTANCE; }
    private static final class Vanilla {
        static final ChunkProperties INSTANCE=load();
        static ChunkProperties load() {
            try (var raw=ChunkProperties.class.getResourceAsStream("chunk-26.4.1.bin");
                 var in=new DataInputStream(Objects.requireNonNull(raw,"26.4.1 chunk properties"))) {
                if(in.readInt()!=0x43435431 || in.readInt()!=37840) throw new IOException("invalid chunk property data");
                int n=in.readUnsignedShort(), plains=in.readUnsignedShort();
                if(n<1 || plains>=n) throw new IOException("invalid biome registry header");
                short[] states=new short[37840];
                for(int i=0; i<states.length; i++) states[i]=in.readShort();
                if(in.read()!=-1) throw new IOException("trailing chunk properties");
                return new ChunkProperties(states,n,plains);
            } catch (IOException e) { throw new IllegalStateException("cannot read built-in chunk properties",e); }
        }
    }
    public int stateCount() { return states.length; }
    public int biomeCount() { return biomeCount; }
    public int plainsBiome() { return plainsBiome; }
    public boolean air(int state) { return (states[state]&AIR)!=0; }
    public boolean ticking(int state) { return (states[state]&TICKING)!=0; }
    public boolean fluid(int state) { return (states[state]&FLUID)!=0; }
    public boolean tickingFluid(int state) { return (states[state]&TICKING_FLUID)!=0; }
    boolean height(int state,int mask) { return ((states[state]>>>4)&mask)!=0; }
}
