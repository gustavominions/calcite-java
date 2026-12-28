package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/**
 * 26.4.1 ChunkSkyLightSources. Stores the lowest direct level-15 sky source in each column;
 * this does not propagate indirect sky light or maintain the engine's section storage.
 * The chunk owner calls update after mutating the referenced chunk.
 */
public final class SkyLightSources {
    public static final int OPEN_BELOW_WORLD = Integer.MIN_VALUE;
    private WorldChunk chunk;
    private final LightStates states;
    private final int bottom, outsideBottom;
    private final int[] lowest = new int[256];

    public SkyLightSources(WorldChunk chunk, LightStates states) {
        this.chunk = Objects.requireNonNull(chunk, "chunk");
        this.states = Objects.requireNonNull(states, "states");
        bottom = chunk.minY();
        outsideBottom = bottom - 1;
        Arrays.fill(lowest, outsideBottom);
    }

    /** Recomputes from the highest filled section, skipping all-air sections as vanilla does. */
    public void fillFrom() {
        Arrays.fill(lowest, outsideBottom);
        int highest = (chunk.highestSectionBase() - bottom) / 16;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int above = 0;
            int found = outsideBottom;
            for (int section = highest; section >= 0 && found == outsideBottom; section--) {
                if (chunk.counts(section).nonEmpty() == 0) {
                    above = 0;
                    continue;
                }
                int low = bottom + section * 16;
                for (int y = low + 15; y >= low; y--) {
                    int below = chunk.block(x, y, z);
                    if (occluded(above, below)) { found = y + 1; break; }
                    above = below;
                }
            }
            lowest[column(x, z)] = found;
        }
    }

    /** Unpublished worker result; accepted only against the exact admission palette cut. */
    static final class Prepared {
        private final WorldChunk.SkySourceCut cut;
        private final int[] lowest;
        private Prepared(WorldChunk.SkySourceCut cut,int[] lowest){this.cut=cut;this.lowest=lowest;}
        boolean matches(WorldChunk body){return cut.matches(body);}
    }
    static Prepared prepare(WorldChunk.SkySourceCut cut,LightStates states){
        int bottom=cut.bottom(),outside=bottom-1;
        int[] lowest=new int[256];int highest=cut.sections()-1;
        while(highest>0&&cut.empty(highest))highest--;
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int above=0,found=outside;
            for(int section=highest;section>=0&&found==outside;section--){
                if(cut.empty(section)){above=0;continue;}
                int low=bottom+section*16;
                for(int y=low+15;y>=low;y--){
                    int below=cut.block(section,x,y,z);
                    if(states.dampening(below)!=0||states.occluded(above,below,LightStates.DOWN)){found=y+1;break;}
                    above=below;
                }
            }
            lowest[x+16*z]=found;
        }
        return new Prepared(cut,lowest);
    }
    boolean install(Prepared prepared){
        if(!prepared.matches(chunk))return false;
        System.arraycopy(prepared.lowest,0,lowest,0,lowest.length);return true;
    }

    /** Updates the two edges meeting the edited block. Returns whether the threshold moved. */
    public boolean update(int x, int y, int z) {
        int i = column(x, z);
        if (y < bottom || y >= chunk.maxYExclusive()) throw new IndexOutOfBoundsException("edit outside world");
        int old = lowest[i];
        if (y + 1 < old) return false;
        int middle = chunk.block(x, y, z);
        if (updateEdge(i, x, z, old, y + 1, chunk.block(x, y + 1, z), middle)) return true;
        return updateEdge(i, x, z, old, y, middle, chunk.block(x, y - 1, z));
    }

    public int lowestSourceY(int x, int z) { return expose(lowest[column(x,z)]); }

    public int highestLowestSourceY() {
        int highest = outsideBottom;
        for (int value : lowest) highest = Math.max(highest, value);
        return expose(highest);
    }

    void requireBody(WorldChunk expected) {
        if (chunk != expected) throw new IllegalStateException("sky sources do not belong to the previous column");
    }

    /** Carry untouched thresholds into the replacement until the owner reports its changed cells. */
    void rebind(WorldChunk previous, WorldChunk fresh) {
        requireBody(previous);
        if (fresh.minY() != bottom || fresh.sectionCount() != chunk.sectionCount()
                || fresh.blockRegistrySize() != states.stateCount())
            throw new IllegalArgumentException("replacement does not match the sky source table");
        chunk = fresh;
    }

    private boolean updateEdge(int col, int x, int z, int oldTop, int edgeY, int top, int down) {
        if (occluded(top, down)) {
            if (edgeY > oldTop) {
                lowest[col] = edgeY;
                return true;
            }
        } else if (edgeY == oldTop) {
            lowest[col] = findBelow(x, z, edgeY - 1, down);
            return true;
        }
        return false;
    }

    private int findBelow(int x, int z, int y, int state) {
        int above = state;
        for (int sy = y - 1; sy >= outsideBottom; sy--) {
            int below = chunk.block(x, sy, z);
            if (occluded(above, below)) return sy + 1;
            above = below;
        }
        return outsideBottom;
    }

    private boolean occluded(int above, int below) {
        return states.dampening(below) != 0 || states.occluded(above, below, LightStates.DOWN);
    }

    private int expose(int y) { return y == outsideBottom ? OPEN_BELOW_WORLD : y; }
    private static int column(int x, int z) {
        return Objects.checkIndex(x,16) + 16 * Objects.checkIndex(z,16);
    }
}
