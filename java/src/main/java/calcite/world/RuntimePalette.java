package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Section palette with zero-bit uniform, indexed, and global registry-ID storage. */
public final class RuntimePalette {
    public enum Kind {
        BLOCK_STATES(16, 4, 8), BIOMES(16, 1, 8), NOISE_BIOMES(4, 1, 3);
        final int side, minBits, localMaxBits;
        Kind(int side, int minBits, int localMaxBits) {
            this.side = side;
            this.minBits = minBits;
            this.localMaxBits = localMaxBits;
        }
        public int entries() { return side * side * side; }
    }
    public record Count(int value, int count) {}
    public record DiskData(int[] palette, long[] data) {
        public DiskData { palette = palette.clone(); data = data == null ? null : data.clone(); }
        @Override public int[] palette() { return palette.clone(); }
        @Override public long[] data() { return data == null ? null : data.clone(); }
    }

    private final Kind kind;
    private final int registry, entries;
    private List<Integer> palette = new ArrayList<>();
    private Map<Integer, Integer> reverse = new HashMap<>();
    private BitStorage values;
    private int[] compactKeys; // native small block palette, only while in Sub4
    private boolean global;
    // Set only by a generator that assigned slots on first encounter and
    // emitted a minimal disk-width word array. Never inferred from unpack().
    private boolean generatedCompact;

    public RuntimePalette(Kind kind, int registry, int initialValue) {
        this.kind = Objects.requireNonNull(kind, "kind");
        if (registry < 1) throw new IllegalArgumentException("registry must not be empty");
        this.registry = registry;
        this.entries = kind.entries();
        checkValue(initialValue);
        add(initialValue);
    }

    /** Only the stock generator's checked direct packer supplies these
     * freshly constructed first-cell keys and already packed words. */
    static RuntimePalette generatedBlocks(int registry,int[] keys,int count,int bits,long[] words){
        return generatedBlocks(registry,keys,count,bits,words,false);
    }
    /** Explicit controlled reference path only. Default fresh generation
     * stays on the scalar nibble body because the measured CPU tradeoff
     * is unfavorable. No boot/provider/loading behavior is changed. */
    static RuntimePalette generatedBlocks(int registry,int[] keys,int count,int bits,long[] words,boolean sub4){
        if(count<2||count>255||bits<4||bits>8||count>(1<<bits))throw new IllegalArgumentException("invalid generated narrow palette");
        var p=new RuntimePalette(Kind.BLOCK_STATES,registry,keys[0]);
        for(int i=1;i<count;i++){p.checkValue(keys[i]);p.add(keys[i]);}
        if(sub4&&bits==4&&count<=8){
            p.values=Sub4BlockWords.narrow(count,words);
            if(p.values!=null){p.compactKeys=new int[8];System.arraycopy(keys,0,p.compactKeys,0,count);}
        }
        if(p.values==null)p.values=new BitStorage(bits,4096,words);
        p.generatedCompact=bits==diskBits(Kind.BLOCK_STATES,count);
        return p;
    }

    /** Native BiomeContainer.from_values_scratch small generated palette
     * path. Keep the old relist behavior if the initial (quart) palette seed
     * is not the first actual block, or more than 16 IDs occur. */
    static RuntimePalette generatedBiomes(int registry,int first,int[] generated){
        if(generated.length!=4096)throw new IllegalArgumentException("expected generated biome section");
        var result=new RuntimePalette(Kind.BIOMES,registry,first);
        if(generated[0]==first){
            int[] keys=new int[16];keys[0]=first;int n=1,last=first;
            for(int v:generated)if(v!=last){
                last=v;int j=0;while(j<n&&keys[j]!=v)j++;
                if(j==n){result.checkValue(v);if(n==16){n=17;break;}keys[n++]=v;}
            }
            if(n==1)return result;
            if(n<=16){
                int bits=bitsFor(n),per=64/bits;
                long[] words=new long[(4096+per-1)/per];
                int local=0;last=first;
                for(int i=0;i<generated.length;i++){
                    int v=generated[i];
                    if(v!=last){last=v;local=0;while(keys[local]!=v)local++;}
                    int w=i/per;words[w]|=(long)local<<((i-w*per)*bits);
                }
                for(int j=1;j<n;j++)result.add(keys[j]);
                result.values=new BitStorage(bits,4096,words);
                result.generatedCompact=true;
                return result;
            }
        }
        for(int i=0;i<generated.length;i++)result.set(i,generated[i]);
        return result;
    }

    /** Preserve the live packet palette, including currently unused local slots.
     * DiskData.pack() deliberately removes unused slots and is not a live clone. */
    RuntimePalette copyExact(){
        var result=new RuntimePalette(kind,registry,palette.isEmpty()?0:palette.getFirst());
        result.palette=new ArrayList<>(palette);result.reverse=new HashMap<>(reverse);
        result.values=values==null?null:new BitStorage(values.bits(),entries,values.words());
        result.global=global;
        result.generatedCompact=generatedCompact;
        result.compactKeys=compactKeys==null?null:compactKeys.clone();
        return result;
    }

    boolean sameExact(RuntimePalette other){
        if(kind!=other.kind||registry!=other.registry||global!=other.global||!palette.equals(other.palette))return false;
        if(values==null||other.values==null)return values==other.values;
        if(values.bits()==other.values.bits())return values.sameWords(other.values);
        // A compact generated section and its ordinary reloaded nibble body
        // have the same exact live slots if their expanded words agree.
        return kind==Kind.BLOCK_STATES&&!global&&bits()==4&&other.bits()==4&&
                java.util.Arrays.equals(packedWords(),other.packedWords());
    }

    public Kind kind() { return kind; }
    public int registrySize() { return registry; }
    public int entries() { return entries; }
    /** Exposed ordinary palette width (wire/NBT minimum is unchanged). */
    public int bits() { return values==null?0:Math.max(kind.minBits,values.bits()); }
    int storageBits(){return values==null?0:values.bits();}
    int storageWords(){int n=storageBits();return n==0?0:(entries+64/n-1)/(64/n);}
    private boolean sub4(){return compactKeys!=null;}
    private long[] packedWords(){return sub4()?Sub4BlockWords.words4(values):values.words();}
    public int get(int x, int y, int z) { return get(index(x, y, z)); }
    public void set(int x, int y, int z, int value) { set(index(x, y, z), value); }
    public int get(int index) {
        Objects.checkIndex(index, entries);
        if(sub4())return compactKeys[values.getSub4(index)];
        int id=values==null?0:values.get(index);
        return global?id:palette.get(id);
    }
    public void set(int index, int value) { getAndSet(index, value); }
    public int getAndSet(int index, int value) {
        int before = get(index);
        checkValue(value);
        if (generatedCompact) {
            if (kind == Kind.BLOCK_STATES && value == before) return before;
            generatedCompact = false;
        }
        if (global) {
            values.set(index, value);
            return before;
        }
        Integer id = reverse.get(value);
        if (id == null) {
            if(sub4()&&palette.size()==1<<values.bits()){
                values=Sub4BlockWords.widen(values);
                if(values.bits()==4)compactKeys=null;
            }
            else if (palette.size() == 1 << bits()) resize();
            id = global ? value : add(value);
        }
        if(sub4())values.setSub4(index,id);
        else if(values!=null)values.set(index,id);
        return before;
    }

    public byte[] wire() { return wire(false); }

    /** Calcite's D271 aligned chunk-packet block palette (ordinary section wire is unchanged). */
    public byte[] wireAligned() { return wire(true); }

    private byte[] wire(boolean alignBlockStates) {
        var out=new SectionWireBuffer(wireSize(alignBlockStates));
        writeWire(out,alignBlockStates);
        return out.finish();
    }
    private boolean alignBlocks(boolean requested,int width){
        return requested&&kind==Kind.BLOCK_STATES&&!global&&width>4&&width<8;
    }
    int wireSize(boolean alignedBlocks){
        int width=bits(),size=1;
        if(!global){
            if(width!=0)size+=SectionWireBuffer.varIntSize(palette.size());
            for(int value:palette)size+=SectionWireBuffer.varIntSize(value);
        }
        if(alignBlocks(alignedBlocks,width))return size+entries;
        if(sub4())return size+(entries>>1);
        return size+storageWords()*Long.BYTES;
    }

    /** The original palette order/width, directly appended into the
     * owner's final section image. No storage words escape or mutate. */
    void writeWire(SectionWireBuffer out,boolean alignedBlocks){
        int width=bits();boolean align=alignBlocks(alignedBlocks,width);
        out.u8(align?8:width);
        if(!global){
            if(width!=0)out.varInt(palette.size());
            for(int value:palette)out.varInt(value);
        }
        if(align)out.alignedBlocks(values);
        else if(sub4())Sub4BlockWords.write4(values,out);
        else if(values!=null)for(int i=0,n=storageWords();i<n;i++)out.i64(values.wordAt(i));
    }

    public DiskData pack() {return pack(false);}

    /** Explicit comparison of native local packing; public default stays scalar. */
    DiskData pack(boolean nativeLocalWords){
        if (values == null) return new DiskData(new int[]{palette.getFirst()}, null);
        if (generatedCompact) {
            // Native pack_direct: the words already encode the disk palette.
            int[] keys = new int[palette.size()];
            for (int i = 0; i < keys.length; i++) keys[i] = palette.get(i);
            return new DiskData(keys,packedWords());
        }
        if(!global)return nativeLocalWords&&kind==Kind.BLOCK_STATES&&registry==37840&&!sub4()?packLocalWords():packLocalScalar();
        Map<Integer, Integer> firstSeen = new LinkedHashMap<>();
        int[] remapped = new int[entries];
        for (int i = 0; i < entries; i++) {
            int value = get(i);
            remapped[i] = firstSeen.computeIfAbsent(value, unused -> firstSeen.size());
        }
        int[] keys = firstSeen.keySet().stream().mapToInt(Integer::intValue).toArray();
        return packedRemapped(keys,remapped);
    }

    // Retained explicit scalar comparison and non-stock/biome fallback.
    private DiskData packLocalScalar(){
        int[] oldToNew=new int[palette.size()], keys=new int[palette.size()];
        java.util.Arrays.fill(oldToNew,-1);
        int[] remapped=new int[entries];
        int count=0;
        for(int i=0;i<entries;i++){
            int old=sub4()?values.getSub4(i):values.get(i);
            int mapped=oldToNew[old];
            if(mapped<0){
                int value=palette.get(old);
                // An unpacked old palette may name the same registry value more
                // than once. Merge duplicates in first *cell* order, not slot order.
                int canonical=reverse.get(value);
                mapped=oldToNew[canonical];
                if(mapped<0){mapped=count;keys[count++]=value;oldToNew[canonical]=mapped;}
                oldToNew[old]=mapped;
            }
            remapped[i]=mapped;
        }
        return packedRemapped(java.util.Arrays.copyOf(keys,count),remapped);
    }

    /** Native std.palette.PalettedContainer.pack, local noncompact block
     * owner. Find the first-cell palette by reading packed words, then
     * write the remapped values directly without a 4096-int staging array.
     * Existing generated compact, global and biome paths are separate. */
    private DiskData packLocalWords(){
        int n=palette.size(),width=values.bits(),each=64/width,words=storageWords();
        int[] remap=new int[n],byValue=new int[n],keys=new int[n];
        Arrays.fill(remap,-1);Arrays.fill(byValue,-1);
        long mask=values.mask(),previous=0;
        boolean havePrevious=false,identity=true;
        int count=0,left=n,at=0;
        for(int w=0;w<words&&left!=0;w++){
            long x=values.wordAt(w);
            int end=Math.min(entries,at+each);
            boolean full=end-at==each;
            if(havePrevious&&full&&x==previous){at=end;continue;}
            if(full){havePrevious=true;previous=x;}
            for(;at<end;at++,x>>>=width){
                int old=(int)(x&mask);
                if(remap[old]>=0)continue;
                int value=palette.get(old),canonical=reverse.get(value),mapped=byValue[canonical];
                if(mapped<0){mapped=count;keys[count++]=value;byValue[canonical]=mapped;}
                remap[old]=mapped;
                identity&=mapped==old;left--;
            }
        }
        int[] resultKeys=Arrays.copyOf(keys,count);
        int stored=diskBits(kind,count);
        if(stored==0)return new DiskData(resultKeys,null);
        // Native identity reuse must not preserve dirty unused bits from a
        // disk-loaded source: every complete word and the final partial
        // word are checked, including widths that don't divide 64.
        if(identity&&stored==width&&cleanLocalPadding(width,each,words))
            return new DiskData(resultKeys,values.words());
        int per=64/stored;
        long[] result=new long[(entries+per-1)/per];
        if(width==4&&stored==4&&(entries&15)==0){
            boolean haveLast=false;long lastIn=0,lastOut=0;
            for(int w=0;w<words;w++){
                long x=values.wordAt(w),original=x;
                if(haveLast&&x==lastIn){result[w]=lastOut;continue;}
                long packed=0;
                for(int j=0;j<16;j++,x>>>=4)packed|=(long)remap[(int)(x&15)]<<(j<<2);
                result[w]=packed;haveLast=true;lastIn=original;lastOut=packed;
            }
        }else{
            at=0;int out=0,put=0,shift=0;long packed=0;
            for(int w=0;w<words;w++){
                long x=values.wordAt(w);
                int end=Math.min(entries,at+each);
                for(;at<end;at++,x>>>=width){
                    packed|=(long)remap[(int)(x&mask)]<<shift;
                    shift+=stored;
                    if(++put==per){result[out++]=packed;put=shift=0;packed=0;}
                }
            }
            if(put!=0)result[out]=packed;
        }
        return new DiskData(resultKeys,result);
    }

    private boolean cleanLocalPadding(int width,int each,int words){
        int full=entries/each,bits=each*width;
        if(bits<64){
            long high=-1L<<bits,dirty=0;
            for(int w=0;w<full;w++)dirty|=values.wordAt(w)&high;
            if(dirty!=0)return false;
        }
        if(full<words){
            long tailMask=-1L<<((entries-full*each)*width);
            if((values.wordAt(full)&tailMask)!=0)return false;
        }
        return true;
    }

    private DiskData packedRemapped(int[] keys,int[] remapped){
        int bits = diskBits(kind, keys.length);
        if (bits == 0) return new DiskData(keys, null);
        BitStorage data = new BitStorage(bits, entries);
        for (int i = 0; i < entries; i++) data.set(i, remapped[i]);
        return new DiskData(keys, data.words());
    }

    public static RuntimePalette unpack(Kind kind, int registry, DiskData packed) {
        int[] keys = packed.palette;
        if (keys.length == 0) throw new IllegalArgumentException("the palette is empty");
        var result = new RuntimePalette(kind, registry, keys[0]);
        for (int key : keys) result.checkValue(key);
        if (keys.length == 1) return result;
        if (packed.data == null) throw new IllegalArgumentException("Missing values for non-zero storage");
        int diskWidth = diskBits(kind, keys.length);
        BitStorage raw;
        try { raw = new BitStorage(diskWidth, result.entries, packed.data); }
        catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Failed to read PalettedContainer: " + e.getMessage(), e);
        }
        result.global = diskWidth > kind.localMaxBits;
        if (result.global) {
            result.palette.clear();
            result.reverse.clear();
            result.values = new BitStorage(bitsFor(registry), result.entries);
        } else {
            result.values = raw;
            for (int i = 1; i < keys.length; i++) result.add(keys[i]);
        }
        for (int i = 0; i < result.entries; i++) {
            int id = raw.get(i);
            if (id < 0 || id >= keys.length)
                throw new IllegalArgumentException("value " + i + " is palette index " + id + ", past the palette's end");
            if (result.global) result.values.set(i, keys[id]);
        }
        return result;
    }

    /** Native map_blocks/light_sources emission lookup. A named but unused
     * local slot is conservative: only occupied packed slots produce visits.
     * Fuse the mapped bytes and their ordered nonzero scan for this owner,
     * without cloning the palette, expanding 4096 cells or retaining counts. */
    void forEachGlowingBlock(LightStates states,java.util.function.IntConsumer visit){
        if(kind!=Kind.BLOCK_STATES)throw new IllegalStateException("expected block palette");
        if(global){
            // The global body carries registry IDs rather than palette slots.
            int bits=values.bits(),per=64/bits,at=0,w=0;
            long mask=values.mask();
            while(at<entries){
                long word=values.wordAt(w++);int end=Math.min(entries,at+per);
                for(;at<end;at++,word>>>=bits)
                    if(states.emission((int)(word&mask))!=0)visit.accept(at);
            }
            return;
        }
        long a=0,b=0,c=0,d=0;int glowing=0,n=palette.size();
        for(int i=0;i<n;i++){
            if(states.emission(palette.get(i))==0)continue;
            glowing++;long bit=1L<<i;
            switch(i>>>6){case 0->a|=bit;case 1->b|=bit;case 2->c|=bit;case 3->d|=bit;}
        }
        if(glowing==0)return;
        if(glowing==n){for(int i=0;i<entries;i++)visit.accept(i);return;}
        int bits=values.bits(),per=64/bits,at=0,w=0;
        long mask=values.mask();
        while(at<entries){
            long word=values.wordAt(w++);int end=Math.min(entries,at+per);
            if(word==0&&(a&1)==0){at=end;continue;}
            for(;at<end;at++,word>>>=bits){
                int slot=(int)(word&mask);
                long mapped=switch(slot>>>6){case 0->a;case 1->b;case 2->c;default->d;};
                if((mapped&(1L<<slot))!=0)visit.accept(at);
            }
        }
    }

    @FunctionalInterface interface PoiVisitor{void add(int index,int type);}
    /** Map the existing stock local palette slots once for native poi.scan.
     * A stale named POI is only a conservative possibility. Emit actual
     * occupied cells in Z/Y/X order, not the underlying Y/Z/X storage order.
     * The global body has no local palette and must still be read. */
    void forEachStockPoi(PoiVisitor visit){
        if(kind!=Kind.BLOCK_STATES)throw new IllegalStateException("expected block palette");
        if(values==null){
            int type=StockPoiStates.type(palette.getFirst());if(type<0)return;
            for(int z=0;z<16;z++)for(int y=0;y<16;y++){
                int at=(y<<8)|(z<<4);
                for(int x=0;x<16;x++)visit.add(at+x,type);
            }
            return;
        }
        if(global){
            for(int z=0;z<16;z++)for(int y=0;y<16;y++){
                int at=(y<<8)|(z<<4);
                for(int x=0;x<16;x++){int type=StockPoiStates.type(values.get(at+x));if(type>=0)visit.add(at+x,type);}
            }
            return;
        }
        int n=palette.size();boolean possible=false;
        for(int i=0;i<n;i++)if(StockPoiStates.type(palette.get(i))>=0){possible=true;break;}
        if(!possible)return;
        byte[] types=new byte[n];
        for(int i=0;i<n;i++)types[i]=(byte)StockPoiStates.type(palette.get(i));
        if(values.bits()==4){
            // A nibble word is one complete X row; visit its actual slots.
            for(int z=0;z<16;z++)for(int y=0;y<16;y++){
                int at=(y<<8)|(z<<4);long word=values.wordAt(at>>4);
                for(int x=0;x<16;x++,word>>>=4){int type=types[(int)(word&15)];if(type>=0)visit.add(at+x,type);}
            }
        }else{
            boolean narrow=sub4();
            for(int z=0;z<16;z++)for(int y=0;y<16;y++){
                int at=(y<<8)|(z<<4);
                for(int x=0;x<16;x++){
                    int i=at+x,type=types[narrow?values.getSub4(i):values.get(i)];
                    if(type>=0)visit.add(i,type);
                }
            }
        }
    }

    public List<Count> counts() {
        if (values == null) return List.of(new Count(palette.getFirst(), entries));
        List<Count> counts = new ArrayList<>();
        if (global) {
            Map<Integer, Integer> tally = new HashMap<>();
            for (int i = 0; i < entries; i++) tally.merge(values.get(i), 1, Integer::sum);
            tally.forEach((id, count) -> counts.add(new Count(id, count)));
        } else {
            int[] tally = new int[palette.size()];
            for(int i=0;i<entries;i++)tally[sub4()?values.getSub4(i):values.get(i)]++;
            for (int i = 0; i < tally.length; i++) if (tally[i] > 0) counts.add(new Count(palette.get(i), tally[i]));
        }
        counts.sort(Comparator.comparingInt(Count::value).thenComparingInt(Count::count));
        return List.copyOf(counts);
    }

    private int index(int x, int y, int z) {
        Objects.checkIndex(x, kind.side); Objects.checkIndex(y, kind.side); Objects.checkIndex(z, kind.side);
        return (y * kind.side + z) * kind.side + x;
    }
    private void checkValue(int value) {
        if (value < 0 || value >= registry)
            throw new IllegalArgumentException("registry value must be from 0 to " + (registry - 1));
    }
    private int add(int value) {
        int id = palette.size();
        palette.add(value);
        if(compactKeys!=null)compactKeys[id]=value;
        reverse.putIfAbsent(value, id);
        return id;
    }
    private void resize() {
        int nextWidth = Math.max(kind.minBits, bits() + 1);
        boolean intoGlobal = nextWidth > kind.localMaxBits;
        var fresh = new RuntimePalette(kind, registry, get(0));
        fresh.global = intoGlobal;
        fresh.values = new BitStorage(intoGlobal ? bitsFor(registry) : nextWidth, entries);
        if (intoGlobal) { fresh.palette.clear(); fresh.reverse.clear(); }
        for (int i = 0; i < entries; i++) {
            int value = get(i);
            Integer existing = fresh.reverse.get(value);
            fresh.values.set(i, intoGlobal ? value : existing != null ? existing : fresh.add(value));
        }
        global = fresh.global; values = fresh.values; palette = fresh.palette; reverse = fresh.reverse;
    }
    private static int bitsFor(int distinct) { return Integer.SIZE - Integer.numberOfLeadingZeros(distinct - 1); }
    private static int diskBits(Kind kind, int distinct) { return distinct <= 1 ? 0 : Math.max(kind.minBits, bitsFor(distinct)); }
}
