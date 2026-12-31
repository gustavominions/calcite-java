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
        if(chunk.stockSkySourceGeometry()&&states==LightStates.vanilla26_4_1()){
            fillStock(bottom,chunk.sectionCount(),chunk::skySourcePalette,states,lowest);return;
        }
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
        int[] lowest=new int[256];
        if(cut.stock()&&states==LightStates.vanilla26_4_1()){
            fillStock(bottom,cut.sections(),cut::palette,states,lowest);
            return new Prepared(cut,lowest);
        }
        int highest=cut.sections()-1;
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
    /** Native SkySources.fill_from, section-major Y-outer active columns.
     * Stock palette identity gates this path: custom/foreign light tables
     * retain the ordinary column traversal, and no holder or cut is changed. */
    private static void fillStock(int bottom,int sections,java.util.function.IntFunction<RuntimePalette> palette,
                                  LightStates states,int[] out){
        Arrays.fill(out,bottom-1);
        int highest=sections-1;
        while(highest>=0&&palette.apply(highest)==null)highest--;
        if(highest<0)return;
        long[] active={-1L,-1L,-1L,-1L};
        int air=states.properties(0);
        var above=new int[256];Arrays.fill(above,air);
        for(int section=highest;section>=0&&(active[0]|active[1]|active[2]|active[3])!=0;section--){
            var cells=palette.apply(section);
            int low=bottom+(section<<4);
            if(cells==null){
                // Resolved columns will never be visited again.
                Arrays.fill(above,air);continue;
            }
            if(cells.bits()==0){
                int below=states.properties(cells.get(0));
                int topY=low+16;
                boolean self=edge(states,below,below);
                for(int w=0;w<4;w++){
                    long left=active[w],bits=left;
                    while(bits!=0){
                        int b=Long.numberOfTrailingZeros(bits),col=(w<<6)|b;long bit=1L<<b;
                        bits&=bits-1;
                        if(edge(states,above[col],below)){
                            out[col]=topY;left&=~bit;
                        }else if(self){
                            out[col]=topY-1;left&=~bit;
                        }else above[col]=below;
                    }
                    active[w]=left;
                }
                continue;
            }
            for(int y=15;y>=0&&(active[0]|active[1]|active[2]|active[3])!=0;y--){
                int row=y<<8,topY=low+y+1;
                for(int w=0;w<4;w++){
                    long left=active[w],bits=left;
                    while(bits!=0){
                        int b=Long.numberOfTrailingZeros(bits),col=(w<<6)|b;long bit=1L<<b;
                        bits&=bits-1;
                        int state=cells.get(row+col);
                        if(state==0&&above[col]==air)continue;
                        int below=states.properties(state);
                        if(edge(states,above[col],below)){
                            out[col]=topY;left&=~bit;
                        }else above[col]=below;
                    }
                    active[w]=left;
                }
            }
        }
    }
    private static boolean edge(LightStates states,int above,int below){
        return (below&15)!=0||states.occludedProperties(above,below,LightStates.DOWN);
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
