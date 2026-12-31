package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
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
        if(count<2||count>255||bits<4||bits>8||count>(1<<bits))throw new IllegalArgumentException("invalid generated narrow palette");
        var p=new RuntimePalette(Kind.BLOCK_STATES,registry,keys[0]);
        for(int i=1;i<count;i++){p.checkValue(keys[i]);p.add(keys[i]);}
        p.values=new BitStorage(bits,4096,words);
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
        return result;
    }

    boolean sameExact(RuntimePalette other){
        return kind==other.kind&&registry==other.registry&&global==other.global&&palette.equals(other.palette)
                &&(values==null?other.values==null:values.sameWords(other.values));
    }

    public Kind kind() { return kind; }
    public int registrySize() { return registry; }
    public int entries() { return entries; }
    public int bits() { return values == null ? 0 : values.bits(); }
    public int get(int x, int y, int z) { return get(index(x, y, z)); }
    public void set(int x, int y, int z, int value) { set(index(x, y, z), value); }
    public int get(int index) {
        Objects.checkIndex(index, entries);
        int id = values == null ? 0 : values.get(index);
        return global ? id : palette.get(id);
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
            if (palette.size() == 1 << bits()) resize();
            id = global ? value : add(value);
        }
        if (values != null) values.set(index, id);
        return before;
    }

    public byte[] wire() { return wire(false); }

    /** Calcite's D271 aligned chunk-packet block palette (ordinary section wire is unchanged). */
    public byte[] wireAligned() { return wire(true); }

    private byte[] wire(boolean alignBlockStates) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            int width = bits();
            boolean align = alignBlockStates && kind == Kind.BLOCK_STATES && !global && width > 4 && width < 8;
            out.writeByte(align ? 8 : width);
            if (!global) {
                if (bits() != 0) writeVarInt(out, palette.size());
                for (int value : palette) writeVarInt(out, value);
            }
            if (align) {
                BitStorage widened = new BitStorage(8, entries);
                for (int i = 0; i < entries; i++) widened.set(i, values.get(i));
                for (long word : widened.words()) out.writeLong(word);
            } else if (values != null) {
                for (long word : values.words()) out.writeLong(word);
            }
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    public DiskData pack() {
        if (values == null) return new DiskData(new int[]{palette.getFirst()}, null);
        if (generatedCompact) {
            // Native pack_direct: the words already encode the disk palette.
            int[] keys = new int[palette.size()];
            for (int i = 0; i < keys.length; i++) keys[i] = palette.get(i);
            return new DiskData(keys, values.words());
        }
        if(!global)return packLocal();
        Map<Integer, Integer> firstSeen = new LinkedHashMap<>();
        int[] remapped = new int[entries];
        for (int i = 0; i < entries; i++) {
            int value = get(i);
            remapped[i] = firstSeen.computeIfAbsent(value, unused -> firstSeen.size());
        }
        int[] keys = firstSeen.keySet().stream().mapToInt(Integer::intValue).toArray();
        return packedRemapped(keys,remapped);
    }

    private DiskData packLocal(){
        int[] oldToNew=new int[palette.size()], keys=new int[palette.size()];
        java.util.Arrays.fill(oldToNew,-1);
        int[] remapped=new int[entries];
        int count=0;
        for(int i=0;i<entries;i++){
            int old=values.get(i);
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

    public List<Count> counts() {
        if (values == null) return List.of(new Count(palette.getFirst(), entries));
        List<Count> counts = new ArrayList<>();
        if (global) {
            Map<Integer, Integer> tally = new HashMap<>();
            for (int i = 0; i < entries; i++) tally.merge(values.get(i), 1, Integer::sum);
            tally.forEach((id, count) -> counts.add(new Count(id, count)));
        } else {
            int[] tally = new int[palette.size()];
            for (int i = 0; i < entries; i++) tally[values.get(i)]++;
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
    private static void writeVarInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~127) != 0) { out.writeByte((value & 127) | 128); value >>>= 7; }
        out.writeByte(value);
    }
}
