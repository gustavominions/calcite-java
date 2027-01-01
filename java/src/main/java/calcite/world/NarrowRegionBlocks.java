package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/** Native Filled.states (u16) after RegionChunk.of, with Region.reach's
 * section-rounded logical length. Only exact stock state IDs enter it. The
 * trimmed suffix is canonical air, not all states classified as air. */
final class NarrowRegionBlocks {
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int SECTION=4096,AIR=0;
    private final int limit;
    private char[] rows;
    private int used;

    private NarrowRegionBlocks(int limit,int used){
        this.limit=limit;this.used=used;rows=new char[used];
    }

    static NarrowRegionBlocks copy(int[] states,int[] nonAir){
        if(FeatureRegion.AIR!=AIR||states.length!=nonAir.length*SECTION||PROPERTIES.stateCount()>65536)
            throw new IllegalArgumentException("expected ordinary narrow stock rows");
        int stored=nonAir.length;
        while(stored>0){
            int from=(stored-1)*SECTION,to=from+SECTION;
            if(states[from]!=AIR||Arrays.mismatch(states,from,to-1,states,from+1,to)!=-1)break;
            nonAir[--stored]=0;
        }
        var result=new NarrowRegionBlocks(states.length,stored*SECTION);
        for(int s=0;s<stored;s++){
            int from=s*SECTION,to=from+SECTION,first=states[from];
            if(Arrays.mismatch(states,from,to-1,states,from+1,to)==-1){
                // The exact stock property lookup validates the range before
                // the unsigned conversion, just as the old dense scan did.
                nonAir[s]=PROPERTIES.air(first)?0:SECTION;
                Arrays.fill(result.rows,from,to,(char)first);
            }else{
                int count=0;
                for(int i=from;i<to;i++){
                    int state=states[i];
                    if(!PROPERTIES.air(state))count++;
                    result.rows[i]=(char)state;
                }
                nonAir[s]=count;
            }
        }
        return result;
    }

    int length(){return limit;}
    int logicalLength(){return used;}
    long retainedBytes(){return (long)rows.length*Character.BYTES;}

    int get(int index){
        Objects.checkIndex(index,limit);
        return index<used?rows[index]:AIR;
    }

    /** A caller that already proved its section is held still gets a strict
     * logical-length bounds check, but does not need the trimmed-air branch. */
    int present(int index){return rows[Objects.checkIndex(index,used)];}

    void set(int index,int state){
        Objects.checkIndex(index,limit);requireState(state);
        if(index>=used)reach(index);
        rows[index]=(char)state;
    }

    private void reach(int index){
        int to=((index>>>12)+1)<<12;
        if(to>rows.length)rows=Arrays.copyOf(rows,Math.min(limit,Math.max(to,rows.length*2)));
        // The unread capacity and every newly allocated char are canonical air.
        // Logical length, not backing capacity, is the native held extent.
        used=to;
    }

    boolean holdsSection(int at){
        if((at&(SECTION-1))!=0||at<0||at>=limit)throw new IndexOutOfBoundsException("section offset "+at);
        return at<used;
    }

    /** Native uniform section fast pass, including missing canonical air. */
    int uniformSection(int at){
        if(!holdsSection(at))return AIR;
        return Arrays.mismatch(rows,at,at+SECTION-1,rows,at+1,at+SECTION)==-1?rows[at]:-1;
    }

    void copySection(int at,int[] into){
        if(into.length<SECTION)throw new IllegalArgumentException("expected section row");
        if(!holdsSection(at)){Arrays.fill(into,0,SECTION,AIR);return;}
        for(int i=0;i<SECTION;i++)into[i]=rows[at+i];
    }

    /** Direct output run scan; private char array never escapes. */
    TerrainRunPairs terrainRunPairs(){return TerrainRunPairs.narrow(rows,used,limit);}

    int[] denseCopy(){
        int[] dense=new int[limit];
        for(int i=0;i<used;i++)dense[i]=rows[i];
        return dense;
    }

    private static void requireState(int state){
        if(state<0||state>=PROPERTIES.stateCount())throw new IllegalArgumentException("invalid narrow stock state "+state);
    }
}
