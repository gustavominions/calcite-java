package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static calcite.world.WorldChunk.Heightmap.*;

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
    /** Rebind the biome palette to the loaded world's numeric registry IDs. */
    public ChunkProperties withBiomeRegistry(int count, int plainsId) {
        if (count < 1 || plainsId < 0 || plainsId >= count)
            throw new IllegalArgumentException("invalid biome registry");
        return count == biomeCount && plainsId == plainsBiome ? this : new ChunkProperties(states, count, plainsId);
    }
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
    /** Section-count and heightmap facts for one appended block state, in registry ID order. */
    public record CustomState(boolean air, boolean ticking, boolean fluid, boolean tickingFluid, boolean blocksMotion) {}

    /**
     * Adds only the facts needed to materialize an unlit column. Shapes, block names and light
     * properties are not present in this table; it does not register these states for live use.
     */
    public ChunkProperties withAppendedStates(List<CustomState> added) {
        var rows = List.copyOf(added);
        if (rows.isEmpty()) return this;
        var all = Arrays.copyOf(states, Math.addExact(states.length, rows.size()));
        int at = states.length;
        for (var state : rows) {
            int value = (state.air() ? AIR : 0) | (state.ticking() ? TICKING : 0)
                    | (state.fluid() ? FLUID : 0) | (state.tickingFluid() ? TICKING_FLUID : 0);
            int heights = state.air() ? 0 : WORLD_SURFACE_WG.mask() | WORLD_SURFACE.mask();
            if (state.fluid()) heights |= MOTION_BLOCKING.mask() | MOTION_BLOCKING_NO_LEAVES.mask();
            if (state.blocksMotion()) heights |= OCEAN_FLOOR_WG.mask() | OCEAN_FLOOR.mask()
                    | MOTION_BLOCKING.mask() | MOTION_BLOCKING_NO_LEAVES.mask();
            all[at++] = (short) (value | (heights << 4));
        }
        return new ChunkProperties(all, biomeCount, plainsBiome);
    }

    public int stateCount() { return states.length; }
    public int biomeCount() { return biomeCount; }
    public int plainsBiome() { return plainsBiome; }
    public boolean air(int state) { return (states[state]&AIR)!=0; }

    /** Count directly from the AIR bit; the caller owns a complete fixed-size section. */
    int countNonAir(int[] blocks,int offset) {
        int air=0;
        for(int end=offset+4096;offset<end;offset++) air += states[blocks[offset]]&AIR;
        return 4096-air;
    }
    int expandAndCountNonAir(char[] from,int[] blocks,int offset) {
        int end=Math.min(offset+4096,from.length);
        int air=(offset+4096-end)*(states[0]&AIR);
        for(;offset<end;offset++) {
            int state=from[offset];
            blocks[offset]=state;
            air += states[state]&AIR;
        }
        return 4096-air;
    }
    public boolean ticking(int state) { return (states[state]&TICKING)!=0; }
    public boolean fluid(int state) { return (states[state]&FLUID)!=0; }
    public boolean tickingFluid(int state) { return (states[state]&TICKING_FLUID)!=0; }
    int heightMask(int state) { return states[state] >>> 4; }
    boolean height(int state,int mask) { return (heightMask(state)&mask)!=0; }
}
