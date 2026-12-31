package calcite.world;

import java.util.BitSet;
import java.util.List;
import java.util.Map;

/** Native Decoration.step_bits and Decorating's nine-quart-column inventory.
 * Only a checked stock registry lends the numerical biome IDs to this owner.
 * The source step rank remains the original sorted global feature index. */
final class StockDecorationSchedule {
    private final int registrySize,words;
    private final int[] offsets;
    private final long[] rows;

    StockDecorationSchedule(int registrySize,List<List<String>> steps,Map<Integer,List<BitSet>> byBiome) {
        if(registrySize<1||registrySize>256||steps.size()>11)
            throw new IllegalArgumentException("not a compact stock decoration schedule");
        this.registrySize=registrySize;
        offsets=new int[12];
        for(int step=0;step<11;step++) {
            int count=step<steps.size()?steps.get(step).size():0;
            if(count>512)throw new IllegalArgumentException("wide stock decoration step");
            offsets[step+1]=offsets[step]+((count+63)>>>6);
        }
        words=offsets[11];
        rows=new long[registrySize*words];
        // Copy the existing sorted ordinal masks. No mutable bitsets or row
        // writers survive construction of this stock schedule.
        for(var source:byBiome.entrySet()) {
            int biome=source.getKey();var masks=source.getValue();
            if(biome<0||biome>=registrySize||masks.size()>11)
                throw new IllegalArgumentException("invalid decoration biome mask");
            for(int step=0;step<masks.size();step++) {
                long[] bits=masks.get(step).toLongArray();
                if(bits.length>offsets[step+1]-offsets[step])throw new IllegalArgumentException("invalid decoration mask");
                System.arraycopy(bits,0,rows,biome*words+offsets[step],bits.length);
            }
        }
    }

    /** Null retains the original scalar validation and dispatch. In particular
     * an ordinary runtime palette may contain unused old slots, so inventory
     * is based on its actual cells, not its palette key table. */
    long[] select(List<List<RuntimePalette>> neighborhood,int sections) {
        if(neighborhood.size()!=9)return null;
        long[] present=new long[(registrySize+63)>>>6];
        int last=-1;
        for(var column:neighborhood) {
            if(column.size()!=sections)return null;
            for(var section:column) {
                if(section.kind()!=RuntimePalette.Kind.NOISE_BIOMES||section.registrySize()!=registrySize)return null;
                int until=section.bits()==0?1:64;
                for(int cell=0;cell<until;cell++) {
                    int value=section.get(cell);
                    if(value==last)continue;
                    if(value<0||value>=registrySize)return null;
                    present[value>>>6]|=1L<<(value&63);
                    last=value;
                }
            }
        }
        // Each biome's row is immutable, so unions commute. The trailing-bit
        // traversal of each step, not the order of biomes, selects the seeds.
        long[] active=new long[words];
        for(int w=0;w<present.length;w++) {
            long bits=present[w];
            while(bits!=0) {
                int id=(w<<6)+Long.numberOfTrailingZeros(bits);
                bits&=bits-1;
                int base=id*words;
                for(int k=0;k<words;k++)active[k]|=rows[base+k];
            }
        }
        return active;
    }

    int firstWord(int step){return offsets[step];}
    int endWord(int step){return offsets[step+1];}
}
