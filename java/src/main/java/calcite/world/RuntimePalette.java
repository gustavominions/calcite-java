package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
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
    private OrderedIds palette = new OrderedIds(2);
    private BitStorage values;
    private boolean global;

    public RuntimePalette(Kind kind, int registry, int initialValue) {
        this.kind = Objects.requireNonNull(kind, "kind");
        if (registry < 1) throw new IllegalArgumentException("registry must not be empty");
        this.registry = registry;
        this.entries = kind.entries();
        checkValue(initialValue);
        add(initialValue);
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
        return global ? id : palette.keys[id];
    }
    public void set(int index, int value) {
        Objects.checkIndex(index, entries);
        checkValue(value);
        setChecked(index, value);
    }
    public int getAndSet(int index, int value) {
        int before = get(index);
        checkValue(value);
        setChecked(index, value);
        return before;
    }
    private void setChecked(int index, int value) {
        if (global) {
            values.set(index, value);
            return;
        }
        int id = palette.find(value);
        if (id < 0) {
            if (palette.size == 1 << bits()) resize();
            id = global ? value : add(value);
        }
        if (values != null) values.set(index, id);
    }

    /** Called only for a validated 64-cell NOISE_BIOMES palette and a sized registry mask.
     * A dictionary key is not evidence of presence: edits may have made it unused. */
    void orNoiseBiomeIds(long[] ids) {
        if (values == null) {
            int id = palette.keys[0];
            ids[id >>> 6] |= 1L << id;
        } else if (global) values.orUsedIds(ids);
        else {
            int[] keys = palette.keys;
            for (int used = values.usedNoiseOrdinals(palette.size); used != 0; used &= used - 1) {
                int id = keys[Integer.numberOfTrailingZeros(used)];
                ids[id >>> 6] |= 1L << id;
            }
        }
    }

    public byte[] wire() { return wire(false); }

    /** Calcite's D271 aligned chunk-packet block palette (ordinary section wire is unchanged). */
    public byte[] wireAligned() { return wire(true); }

    private byte[] wire(boolean alignBlockStates) {
        byte[] bytes = new byte[wireSize(alignBlockStates)];
        writeWire(bytes, 0, alignBlockStates);
        return bytes;
    }

    private boolean align(boolean alignBlockStates, int width) {
        return alignBlockStates && kind == Kind.BLOCK_STATES && !global && width > 4 && width < 8;
    }

    int wireSize(boolean alignBlockStates) {
        int width = bits();
        int bytes = 1;
        if (!global) {
            if (width != 0) bytes += varIntSize(palette.size);
            for (int i = 0; i < palette.size; i++) bytes += varIntSize(palette.keys[i]);
        }
        if (values != null) bytes += align(alignBlockStates, width) ? entries : values.wireBytes();
        return bytes;
    }

    int writeWire(byte[] out, int offset, boolean alignBlockStates) {
        int width = bits();
        boolean align = align(alignBlockStates, width);
        out[offset++] = (byte) (align ? 8 : width);
        if (!global) {
            if (width != 0) offset = writeVarInt(out, offset, palette.size);
            for (int i = 0; i < palette.size; i++) offset = writeVarInt(out, offset, palette.keys[i]);
        }
        if (align) return values.writeAlignedBytes(out, offset);
        return values == null ? offset : values.writeWords(out, offset);
    }

    public DiskData pack() {
        if (values == null) return new DiskData(new int[]{palette.keys[0]}, null);
        int[] indices = values.values();
        var firstSeen = new OrderedIds(global ? 16 : Math.min(16, palette.size));
        if (global) {
            for (int i = 0; i < entries; i++) indices[i] = firstSeen.id(indices[i]);
        } else {
            int[] remapped = new int[palette.size];
            for (int i = 0; i < entries; i++) {
                int raw = indices[i];
                int mapped = remapped[raw];
                if (mapped == 0) remapped[raw] = mapped = firstSeen.id(palette.keys[raw]) + 1;
                indices[i] = mapped - 1;
            }
        }
        int[] keys = Arrays.copyOf(firstSeen.keys, firstSeen.size);
        int bits = diskBits(kind, keys.length);
        if (bits == 0) return new DiskData(keys, null);
        int perWord = Long.SIZE / bits;
        long[] words = new long[(entries + perWord - 1) / perWord];
        int at = 0;
        for (int word = 0; word < words.length; word++) {
            int end = Math.min(at + perWord, entries);
            for (int shift = 0; at < end; shift += bits) words[word] |= (long) indices[at++] << shift;
        }
        return new DiskData(keys, words);
    }

    /** Slots contain insertion indices plus one, so every registry ID is representable. */
    static final class OrderedIds {
        private int[] keys, slots;
        private int size;

        OrderedIds(int expected) {
            int capacity = Integer.highestOneBit(Math.max(1, expected - 1)) << 1;
            keys = new int[capacity];
            slots = new int[capacity * 2];
        }

        int[] toArray() { return Arrays.copyOf(keys, size); }

        int find(int value) { return slots[slot(value)] - 1; }

        /** Unpack accepts duplicate IDs; preserve their indices but reverse-map the first. */
        int append(int value) {
            ensureCapacity();
            int slot = slot(value);
            keys[size] = value;
            if (slots[slot] == 0) slots[slot] = size + 1;
            return size++;
        }

        private void ensureCapacity() {
            if (size < keys.length) return;
            keys = Arrays.copyOf(keys, size * 2);
            slots = new int[keys.length * 2];
            for (int i = 0; i < size; i++) {
                int slot = slot(keys[i]);
                if (slots[slot] == 0) slots[slot] = i + 1;
            }
        }

        int id(int value) {
            int slot = slot(value);
            int found = slots[slot];
            if (found != 0) return found - 1;
            if (size == keys.length) {
                ensureCapacity();
                slot = slot(value);
            }
            keys[size] = value;
            slots[slot] = size + 1;
            return size++;
        }

        private int slot(int key) {
            int mask = slots.length - 1;
            int hash = key * 0x9e3779b9;
            int slot = (hash ^ (hash >>> 16)) & mask;
            while (slots[slot] != 0 && keys[slots[slot] - 1] != key) slot = (slot + 1) & mask;
            return slot;
        }
    }

    /** Ordinary generator sections keep air at ordinal zero, even if no voxel uses it. */
    static RuntimePalette generatedBlocks(PackedPalette source, int registry) {
        Kind kind = Kind.BLOCK_STATES;
        if (source.size() != kind.entries()) throw new IllegalArgumentException("expected a block section");
        int[] keys = source.palette();
        if (keys.length == 1) return new RuntimePalette(kind, registry, keys[0]);
        var result = new RuntimePalette(kind, registry, 0);
        int[] mapped = new int[keys.length];
        for (int i = 0; i < keys.length; i++) {
            result.checkValue(keys[i]);
            if (keys[i] != 0) mapped[i] = result.add(keys[i]);
        }
        int width = diskBits(kind, result.palette.size);
        result.global = width > kind.localMaxBits;
        if (!result.global && keys[0] == 0 && width == source.bits()) {
            result.values = source.copyStorage();
        } else {
            if (result.global) {
                mapped = keys;
                result.palette = null;
                width = bitsFor(registry);
            }
            result.values = new BitStorage(width, result.entries);
            source.copyOrdinalsTo(result.values, mapped);
        }
        return result;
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
            result.palette = null;
            result.values = new BitStorage(bitsFor(registry), result.entries);
        } else {
            result.values = raw;
            for (int i = 1; i < keys.length; i++) result.add(keys[i]);
        }
        int invalid = raw.firstOutsidePalette(keys.length);
        if (invalid >= 0) throw new IllegalArgumentException("value " + invalid + " is palette index "
                + raw.get(invalid) + ", past the palette's end");
        if (result.global) result.values.copyRemappedFrom(raw, keys);
        return result;
    }

    /** Call only with newly decoded arrays; the local storage may retain the words. */
    static RuntimePalette unpackLocalOwned(Kind kind, int registry, int[] keys, long[] words) {
        if (keys.length > (1 << kind.localMaxBits))
            return unpack(kind, registry, new DiskData(keys, words));
        if (keys.length == 0) throw new IllegalArgumentException("the palette is empty");
        var result = new RuntimePalette(kind, registry, keys[0]);
        for (int key : keys) result.checkValue(key);
        if (keys.length == 1) return result;
        if (words == null) throw new IllegalArgumentException("Missing values for non-zero storage");
        BitStorage raw;
        try { raw = BitStorage.fromOwnedWords(diskBits(kind, keys.length), result.entries, words); }
        catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Failed to read PalettedContainer: " + e.getMessage(), e);
        }
        result.values = raw;
        for (int i = 1; i < keys.length; i++) result.add(keys[i]);
        int invalid = raw.firstOutsidePalette(keys.length);
        if (invalid >= 0) throw new IllegalArgumentException("value " + invalid + " is palette index "
                + raw.get(invalid) + ", past the palette's end");
        return result;
    }

    public List<Count> counts() {
        if (values == null) return List.of(new Count(palette.keys[0], entries));
        List<Count> counts = new ArrayList<>();
        if (global) {
            var ids = new OrderedIds(16);
            int[] tally = new int[16];
            for (int i = 0; i < entries; i++) {
                int id = ids.id(values.get(i));
                if (id == tally.length) tally = Arrays.copyOf(tally, tally.length * 2);
                tally[id]++;
            }
            for (int i = 0; i < ids.size; i++) counts.add(new Count(ids.keys[i], tally[i]));
        } else {
            int[] tally = new int[palette.size];
            values.tally(tally);
            for (int i = 0; i < tally.length; i++) if (tally[i] > 0) counts.add(new Count(palette.keys[i], tally[i]));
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
    private int add(int value) { return palette.append(value); }
    private void resize() {
        int nextWidth = Math.max(kind.minBits, bits() + 1);
        boolean intoGlobal = nextWidth > kind.localMaxBits;
        if (values == null && !intoGlobal) {
            // The only existing value is already index zero; no cells need remapping.
            values = new BitStorage(nextWidth, entries);
            return;
        }
        var fresh = new BitStorage(intoGlobal ? bitsFor(registry) : nextWidth, entries);
        if (intoGlobal) {
            fresh.copyRemappedFrom(values, palette.keys);
            palette = null;
        } else {
            var ids = new OrderedIds(palette.size);
            int[] remap = new int[palette.size];
            int[] indices = values.values();
            for (int i = 0; i < entries; i++) {
                int raw = indices[i];
                int mapped = remap[raw];
                if (mapped == 0) remap[raw] = mapped = ids.id(palette.keys[raw]) + 1;
                indices[i] = mapped - 1;
            }
            fresh.copyOrdinalsFrom(indices);
            palette = ids;
        }
        global = intoGlobal;
        values = fresh;
    }
    private static int bitsFor(int distinct) { return Integer.SIZE - Integer.numberOfLeadingZeros(distinct - 1); }
    private static int diskBits(Kind kind, int distinct) { return distinct <= 1 ? 0 : Math.max(kind.minBits, bitsFor(distinct)); }
    private static int varIntSize(int value) {
        return (38 - Integer.numberOfLeadingZeros(value | 1)) / 7;
    }

    private static int writeVarInt(byte[] out, int offset, int value) {
        while ((value & ~127) != 0) { out[offset++] = (byte) ((value & 127) | 128); value >>>= 7; }
        out[offset++] = (byte) value;
        return offset;
    }
}
