package calcite.world;

/** Native Chunk's six ordinary in-memory height maps, with lazy WG slots
 * and the immutable shared-height image. Only a held chunk's own owner
 * may edit its body. A shared height image contains no writable reference
 * exposed outside this class; a write detaches all packed maps first. */
final class StockHeightmaps {
    private static final int COUNT=6,CELLS=256,WS=1,WS_WG=0,OF_WG=2;
    private final int bottom,bits;
    private static final class Image {
        final BitStorage[] maps;
        final int[] uniform;
        final short[] surface;
        Image(BitStorage[] maps,int[] uniform,short[] surface){
            this.maps=maps;this.uniform=uniform;this.surface=surface;
        }
        boolean shared(){return uniform!=null;}
    }
    private volatile Image image;

    StockHeightmaps(int bottom,int sections){
        this.bottom=bottom;bits=Integer.SIZE-Integer.numberOfLeadingZeros(sections*16);
        var maps=new BitStorage[COUNT];
        // Native Chunk.of and of_mixed: four live maps immediately; the
        // two WG maps stay zero-bit until actually set or primed.
        for(int i=0;i<COUNT;i++)if(i!=WS_WG&&i!=OF_WG)maps[i]=new BitStorage(bits,CELLS);
        image=new Image(maps,null,null);
    }
    private StockHeightmaps(int bottom,int bits,Image shared){
        this.bottom=bottom;this.bits=bits;image=shared;
    }

    int get(int kind,int col){
        Image current=image;
        if(current.shared()&&kind==WS)return Short.toUnsignedInt(current.surface[col]);
        return get(current.maps[kind],col);
    }
    int height(int kind,int col){
        Image current=image;
        if(current.shared()){
            int uniform=current.uniform[kind];
            if(uniform!=Integer.MIN_VALUE)return uniform;
            if(kind==WS)return bottom+Short.toUnsignedInt(current.surface[col]);
        }
        return bottom+get(current.maps[kind],col);
    }
    private static int get(BitStorage map,int col){return map==null?0:map.get(col);}
    long[] words(int kind){
        var slot=image.maps[kind];
        return slot==null?new long[(CELLS+64/bits-1)/(64/bits)]:slot.words();
    }

    // Native share(): retain the entire packed maps, including any raw
    // padding, plus an absolute uniform cache and relative u16 surface.
    // Only one freeze is needed for multiple immutable prototype copies.
    synchronized StockHeightmaps fork(){
        Image current=image;
        if(!current.shared()){
            int[] uniform=new int[COUNT];var surface=new short[CELLS];
            for(int i=0;i<COUNT;i++){
                BitStorage map=current.maps[i];int first=get(map,0);
                uniform[i]=bottom+first;
                if(map!=null)for(int col=1;col<CELLS;col++)if(map.get(col)!=first){
                    uniform[i]=Integer.MIN_VALUE;break;
                }
            }
            for(int col=0;col<CELLS;col++)surface[col]=(short)get(current.maps[WS],col);
            current=new Image(current.maps,uniform,surface);image=current;
        }
        return new StockHeightmaps(bottom,bits,current);
    }

    // Native own_heightmaps(): detach the whole map set, preserving
    // zero-bit WG slots and every original packed bit, not just values.
    private Image own(){
        Image current=image;
        if(current.shared()){
            var maps=new BitStorage[COUNT];
            for(int i=0;i<COUNT;i++)if(current.maps[i]!=null)
                maps[i]=BitStorage.take(bits,CELLS,current.maps[i].words());
            current=new Image(maps,null,null);image=current;
        }
        return current;
    }
    private BitStorage ensure(Image current,int kind){
        var slot=current.maps[kind];
        if(slot==null)current.maps[kind]=slot=new BitStorage(bits,CELLS);
        return slot;
    }
    synchronized void set(int kind,int col,int value){ensure(own(),kind).set(col,value);}
    /** Input has already passed the ordinary width/value checks and is owned. */
    synchronized void replace(int kind,BitStorage map){own().maps[kind]=map;}
    /** Native prime_heightmaps detaches before walking, and ensures each
     * requested map only if it found a nonempty top section. */
    synchronized void preparePrime(int selected,boolean nonempty){
        Image current=own();
        if(nonempty)for(int k=0;k<COUNT;k++)if((selected&(1<<k))!=0)ensure(current,k);
    }

    boolean sameWords(int kind,StockHeightmaps other){
        return bits==other.bits&&sameSlot(image.maps[kind],other.image.maps[kind]);
    }
    boolean sameWords(int kind,BitStorage other){return other!=null&&other.bits()==bits&&sameSlot(image.maps[kind],other);}
    private static boolean sameSlot(BitStorage a,BitStorage b){
        if(a==b)return true;
        if(a!=null&&b!=null)return a.sameWords(b);
        var map=a==null?b:a;
        // Native hm_slot_eq: zero-bit and a full zero array compare equal,
        // but dirty packed padding makes the stored arrays different.
        int n=(map.capacity()+64/map.bits()-1)/(64/map.bits());
        for(int i=0;i<n;i++)if(map.wordAt(i)!=0)return false;
        return true;
    }

    // Package test facts, never a source of mutation or a lease.
    int allocatedSlots(){int n=0;for(var slot:image.maps)if(slot!=null)n++;return n;}
    boolean shares(StockHeightmaps other){Image current=image;return current.shared()&&other!=null&&other.image==current;}
}
