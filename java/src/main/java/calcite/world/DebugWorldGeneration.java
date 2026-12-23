package calcite.world;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/** The debug level's empty base terrain and its block-state and entity display grids. */
public final class DebugWorldGeneration {
    public static final int BARRIER_Y=60, STATES_Y=70, MOB_Y=70, MOB_BABY_Y=76, ENTITY_SPACING=8;
    private static final int STATES=VanillaWorldRegistries.v26_4_1().blockStates().size();
    private static final int BARRIER=SurfaceAssets.state("minecraft:barrier");
    private static final int AIR=SurfaceAssets.state("minecraft:air");
    private DebugWorldGeneration() {}

    /** The state shown at a block coordinate, in block-state registry order. */
    public static int stateAt(int x,int z) {
        if(x<=0||z<=0||(x&1)==0||(z&1)==0) return AIR;
        int width=width(STATES), height=height(STATES,width);
        int gx=x/2,gz=z/2;
        if(gx>=width||gz>=height) return AIR;
        int index=gx*width+gz;
        return index<STATES?index:AIR;
    }

    /** Entity registry index displayed at the negative-coordinate grid, if any. */
    public static OptionalInt entityAt(int count,int x,int z) {
        if(count<=0||x>=0||z>=0||x==Integer.MIN_VALUE||z==Integer.MIN_VALUE) return OptionalInt.empty();
        int nx=-x,nz=-z;
        if(nx%ENTITY_SPACING!=0||nz%ENTITY_SPACING!=0) return OptionalInt.empty();
        int width=width(count),height=height(count,width);
        int gx=(nx-1)/ENTITY_SPACING,gz=(nz-1)/ENTITY_SPACING;
        if(gx>=width||gz>=height) return OptionalInt.empty();
        long index=(long)gx*width+gz;
        return index<count?OptionalInt.of((int)index):OptionalInt.empty();
    }

    /** The pinned entity type registry has 163 entries; the debug grid uses 8-block spacing. */
    static boolean hasDisplayEntities(ChunkPos at) {
        if(at.x()>=0||at.z()>=0)return false;
        long baseX=(long)at.x()*16,baseZ=(long)at.z()*16;
        if(baseX<Integer.MIN_VALUE||baseZ<Integer.MIN_VALUE)return false;
        for(int dx=0;dx<16;dx+=ENTITY_SPACING)for(int dz=0;dz<16;dz+=ENTITY_SPACING)
            if(entityAt(163,(int)baseX+dx,(int)baseZ+dz).isPresent())return true;
        return false;
    }

    private static int width(int count) { return (int)Math.ceil((float)Math.sqrt((float)count)); }
    private static int height(int count,int width) { return (int)Math.ceil((float)count/(float)width); }

    /** Native place_debug places the barrier and grid state in x-then-z order, with flags 2.
     * Use the regular region owner so the displayed blocks leave their POIs, proto entity markers
     * and postprocessing positions rather than a visual-only terrain approximation. */
    static void place(FeatureRegion region,ChunkPos pos) {
        int ox=pos.x()<<4,oz=pos.z()<<4;
        for(int dx=0;dx<16;dx++)for(int dz=0;dz<16;dz++){
            int x=ox+dx,z=oz+dz;
            region.set(new FeatureRegion.Pos(x,BARRIER_Y,z),BARRIER,2);
            region.set(new FeatureRegion.Pos(x,STATES_Y,z),stateAt(x,z),2);
        }
    }

    /** The debug generator's base column is empty, including at the display heights. */
    public static NoiseTerrain.Chunk terrain(NoiseTerrain.Level level) {
        return display(new ChunkPos(0,0),level,false);
    }

    /** Apply the block display to one chunk. Entity display spawning is a separate stage. */
    public static NoiseTerrain.Chunk decorate(ChunkPos pos,NoiseTerrain.Level level) {
        return display(Objects.requireNonNull(pos),level,true);
    }

    private static NoiseTerrain.Chunk display(ChunkPos pos,NoiseTerrain.Level level,boolean decorate) {
        Objects.requireNonNull(level);
        int[] blocks=new int[level.height()*256],floor=new int[256],surface=new int[256];
        Arrays.fill(blocks,AIR);
        Arrays.fill(floor,level.minY()); Arrays.fill(surface,level.minY());
        if(decorate) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int col=(z<<4)|x;
            if(BARRIER_Y>=level.minY()&&BARRIER_Y<level.topExclusive())
                blocks[((BARRIER_Y-level.minY())<<8)|col]=BARRIER;
            if(STATES_Y>=level.minY()&&STATES_Y<level.topExclusive()) {
                int state=stateAt((pos.x()<<4)+x,(pos.z()<<4)+z);
                blocks[((STATES_Y-level.minY())<<8)|col]=state;
            }
        }
        return new NoiseTerrain.Chunk(level,blocks,floor,surface,
                java.util.Collections.nCopies(level.height()>>4,List.of()));
    }
}
