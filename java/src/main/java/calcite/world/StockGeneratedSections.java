package calcite.world;

import java.util.Arrays;

/** Native generator.to_chunk_view: direct narrow stock section packing, with
 * a touched-ID LUT local to this materialization and exact precomputed counts. */
final class StockGeneratedSections {
    record Packed(RuntimePalette palette,WorldChunk.Counts counts){}
    private static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    private static final int N=4096, MISSING=255;
    private byte[] lookup,indices;
    private int[] keys,counts,narrowSection;
    private long[] nibbles;
    private int used;

    /** Only held narrow sections need a local widened row for the existing
     * stock packer. Reuse it across sections; trimmed suffixes pack as air. */
    Packed pack(NarrowRegionBlocks states,int at){
        int uniform=states.uniformSection(at);
        if(uniform>=0)return new Packed(new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),uniform),properties(uniform,N));
        if(narrowSection==null)narrowSection=new int[N];
        states.copySection(at,narrowSection);
        return pack(narrowSection,0);
    }

    Packed pack(int[] states,int at){
        int first=states[at],i=1;
        requireState(first);
        while(i<N&&states[at+i]==first)i++;
        if(i==N){
            var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),first);
            return new Packed(p,properties(first,N));
        }
        if(lookup==null){
            lookup=new byte[PROPS.stateCount()];Arrays.fill(lookup,(byte)MISSING);
            keys=new int[MISSING];counts=new int[MISSING];nibbles=new long[256];
        }
        try{
            // Native pack_section_4bit_u16, preserving first appearance and
            // recognizing entire equal-state rows before nibble construction.
            boolean overflow=false;
            for(int w=0;w<256&&!overflow;w++){
                int row=at+(w<<4),v0=states[row],k=1;
                while(k<16&&states[row+k]==v0)k++;
                if(k==16){
                    int p=slot(v0,16);
                    if(p==MISSING){overflow=true;break;}
                    counts[p]+=16;nibbles[w]=p*0x1111111111111111L;
                }else{
                    long word=0;
                    for(k=0;k<16;k++){
                        int p=slot(states[row+k],16);
                        if(p==MISSING){overflow=true;break;}
                        counts[p]++;word|=(long)p<<(k<<2);
                    }
                    nibbles[w]=word;
                }
            }
            if(!overflow)return direct(4,nibbles);
        }finally{clear();}
        // Native wide local pass uses 255 as its LUT's missing sentinel,
        // so a new 256th ID uses the general PalettedContainer fallback.
        if(indices==null)indices=new byte[N];
        try{
            for(i=0;i<N;i++){
                int p=slot(states[at+i],MISSING);
                if(p==MISSING)return fallback(states,at);
                indices[i]=(byte)p;counts[p]++;
            }
            int bits=32-Integer.numberOfLeadingZeros(used-1),per=64/bits;
            long[] words=new long[(N+per-1)/per];
            for(int w=0,i0=0;w<words.length;w++){
                long word=0;int end=Math.min(N,i0+per);
                for(int j=i0;j<end;j++)word|=(long)(indices[j]&255)<<((j-i0)*bits);
                words[w]=word;i0=end;
            }
            return direct(bits,words);
        }finally{clear();}
    }
    private int slot(int state,int limit){
        requireState(state);int p=lookup[state]&255;
        if(p!=MISSING)return p;
        if(used==limit)return MISSING;
        keys[used]=state;counts[used]=0;lookup[state]=(byte)used;return used++;
    }
    private void clear(){for(int i=0;i<used;i++)lookup[keys[i]]=(byte)MISSING;used=0;}
    private static void requireState(int id){if(id<0||id>=PROPS.stateCount())throw new IllegalArgumentException("invalid stock generated state "+id);}
    private Packed direct(int bits,long[] words){
        var palette=RuntimePalette.generatedBlocks(PROPS.stateCount(),keys,used,bits,words);
        int ne=0,tk=0,fl=0,tf=0;
        for(int i=0;i<used;i++){
            int state=keys[i],n=counts[i];if(PROPS.air(state))continue;
            ne+=n;if(PROPS.ticking(state))tk+=n;
            if(PROPS.fluid(state)){fl+=n;if(PROPS.tickingFluid(state))tf+=n;}
        }
        return new Packed(palette,new WorldChunk.Counts(ne,tk,fl,tf));
    }
    private Packed fallback(int[] states,int at){
        var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),0);
        int ne=0,tk=0,fl=0,tf=0;
        for(int i=0;i<N;i++){
            int v=states[at+i];p.set(i,v);if(PROPS.air(v))continue;
            ne++;if(PROPS.ticking(v))tk++;if(PROPS.fluid(v)){fl++;if(PROPS.tickingFluid(v))tf++;}
        }
        return new Packed(p,new WorldChunk.Counts(ne,tk,fl,tf));
    }
    private static WorldChunk.Counts properties(int v,int n){
        if(PROPS.air(v))return new WorldChunk.Counts(0,0,0,0);
        boolean fluid=PROPS.fluid(v);
        return new WorldChunk.Counts(n,PROPS.ticking(v)?n:0,fluid?n:0,fluid&&PROPS.tickingFluid(v)?n:0);
    }
}
