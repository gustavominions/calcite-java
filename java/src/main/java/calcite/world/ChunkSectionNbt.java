package calcite.world;

import calcite.wire.NbtCodec.ByteArrayTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Structured 26.4.1 section data. Disk palettes use names/properties, not runtime IDs. */
public final class ChunkSectionNbt {
    /** Implemented by the loaded world's block/biome registries, including data packs. */
    public interface Registry {
        int size();
        Tag encode(int id);
        int decode(Tag name);
    }

    private final CompoundTag original;
    private final int y;

    public ChunkSectionNbt(CompoundTag original) {
        this.original = Objects.requireNonNull(original, "section NBT");
        if (!(original.children().get("Y") instanceof ByteTag tag))
            throw new IllegalArgumentException("chunk section Y must be a byte");
        y = tag.value();
    }

    public static ChunkSectionNbt create(int y) {
        if (y < Byte.MIN_VALUE || y > Byte.MAX_VALUE) throw new IllegalArgumentException("section y must fit a byte");
        return new ChunkSectionNbt(new CompoundTag(Map.of("Y", new ByteTag((byte) y))));
    }

    public int y() { return y; }
    public CompoundTag tag() { return original; }

    private CompoundTag container(RuntimePalette.Kind kind) {
        Tag encoded = original.children().get(name(kind));
        if (encoded == null) return null;
        if (!(encoded instanceof CompoundTag container))
            throw new IllegalArgumentException("section " + name(kind) + " must be a compound");
        return container;
    }

    private static List<Tag> entries(CompoundTag container, RuntimePalette.Kind kind) {
        if (!(container.children().get("palette") instanceof ListTag palette))
            throw new IllegalArgumentException("section " + name(kind) + " has wrong palette type");
        return palette.elements();
    }

    private static int decode(RuntimePalette.Kind kind, Registry registry, Tag item) {
        Tag value = unwrappedPaletteEntry(item);
        if (!validEntry(kind, value)) throw new IllegalArgumentException("wrong NBT tag in section palette");
        return registry.decode(value);
    }

    private static LongArrayTag storage(CompoundTag container) {
        Tag storage = container.children().get("data");
        if (storage != null && !(storage instanceof LongArrayTag))
            throw new IllegalArgumentException("section palette data must be a long array");
        return (LongArrayTag) storage;
    }

    public Optional<RuntimePalette> palette(RuntimePalette.Kind kind, Registry registry) {
        var container = container(kind);
        if (container == null) return Optional.empty();
        int[] ids = entries(container,kind).stream().mapToInt(item -> decode(kind,registry,item)).toArray();
        var storage = storage(container);
        long[] words = storage == null ? null : storage.value();
        return Optional.of(RuntimePalette.unpack(kind, registry.size(), new RuntimePalette.DiskData(ids, words)));
    }

    // Even an unused container must be sound before a fast load may accept the section.
    void validatePalette(RuntimePalette.Kind kind, Registry registry) {
        var container = container(kind);
        if (container == null) return;
        var keys = entries(container,kind);
        int count = keys.size();
        if (count == 0) throw new IllegalArgumentException("the palette is empty");
        for (Tag item : keys) {
            int id = decode(kind,registry,item);
            if (id < 0 || id >= registry.size()) throw new IllegalArgumentException("palette value outside registry");
        }
        var words = storage(container);
        if (count == 1) return;
        int bits = Math.max(kind.minBits, Integer.SIZE - Integer.numberOfLeadingZeros(count - 1));
        int perWord = Long.SIZE / bits, entries = kind.entries();
        if (words == null || words.length() != (entries + perWord - 1) / perWord)
            throw new IllegalArgumentException("wrong packed section palette length");
        long mask = (1L << bits) - 1;
        if (count == mask + 1) return;
        for (int i = 0, left = entries; left > 0; i++, left -= perWord) {
            long word = words.get(i);
            for (int j = 0; j < Math.min(perWord,left); j++, word >>>= bits)
                if ((word & mask) >= count) throw new IllegalArgumentException("packed index outside section palette");
        }
    }

    public ChunkSectionNbt withPalette(RuntimePalette.Kind kind, Registry registry, RuntimePalette value) {
        return withPalette(kind,registry,value,false);
    }

    /** Same ordinary named-palette writer for the local word-stream A/B. */
    ChunkSectionNbt withPalette(RuntimePalette.Kind kind, Registry registry, RuntimePalette value,boolean nativeLocalWords) {
        Objects.requireNonNull(registry, "registry");
        if (value == null) return with(name(kind), null);
        if (value.kind() != kind || value.registrySize() != registry.size())
            throw new IllegalArgumentException("section palette and registry do not match");
        var packed = value.pack(nativeLocalWords);
        int[] ids=packed.palette();
        ListTag palette=StockPaletteSaveTables.palette(kind,registry,ids);
        if(palette==null){
            List<Tag> names=new ArrayList<>();
            for(int id:ids){
                Tag tag=registry.encode(id);
                if(!validEntry(kind,tag))throw new IllegalArgumentException("wrong NBT type for " + kind + " registry entry " + id);
                names.add(tag);
            }
            palette=binaryPaletteList(names);
        }
        var fields = new LinkedHashMap<String, Tag>();
        long[] words = packed.data();
        if (words != null) fields.put("data", new LongArrayTag(words));
        fields.put("palette", palette);
        if (original.children().get(name(kind)) instanceof CompoundTag prior) {
            for (var e : prior.children().entrySet()) {
                if (!e.getKey().equals("data") && !e.getKey().equals("palette"))
                    fields.put(e.getKey(), e.getValue());
            }
        }
        return with(name(kind), new CompoundTag(fields));
    }

    public Optional<NibbleLayer> light(boolean sky) {
        Tag tag = original.children().get(sky ? "SkyLight" : "BlockLight");
        if (tag == null) return Optional.empty();
        if (!(tag instanceof ByteArrayTag bytes)) throw new IllegalArgumentException("section light must be a byte array");
        return Optional.of(NibbleLayer.fromBytes(bytes.value()));
    }

    public ChunkSectionNbt withLight(boolean sky, NibbleLayer layer) {
        return with(sky ? "SkyLight" : "BlockLight", layer == null ? null : new ByteArrayTag(layer.toBytes()));
    }

    private ChunkSectionNbt with(String key, Tag value) {
        var fields = new LinkedHashMap<>(original.children());
        if (value == null) fields.remove(key);
        else fields.put(key, value);
        return nativeOrder(fields);
    }

    ChunkSectionNbt nativeOrder() {
        return nativeOrder(new LinkedHashMap<>(original.children()));
    }

    private static ChunkSectionNbt nativeOrder(LinkedHashMap<String, Tag> fields) {
        // Matches the section-field iteration order from the upstream 26.4.1 chunk writer.
        var ordered = new LinkedHashMap<String, Tag>();
        for (String name : List.of("noise_biomes", "block_states", "SkyLight", "biomes", "BlockLight", "Y")) {
            Tag tag = fields.remove(name);
            if (tag != null) ordered.put(name, tag);
        }
        ordered.putAll(fields);
        return new ChunkSectionNbt(new CompoundTag(ordered));
    }

    private static String name(RuntimePalette.Kind kind) {
        return switch (kind) {
            case BLOCK_STATES -> "block_states";
            case BIOMES -> "biomes";
            case NOISE_BIOMES -> "noise_biomes";
        };
    }
    private static boolean validEntry(RuntimePalette.Kind kind, Tag tag) {
        return tag != null && (tag.type() == 8 || kind == RuntimePalette.Kind.BLOCK_STATES && tag.type() == 10);
    }

    // Binary NBT uses a list of compounds and the empty key for heterogeneous list entries.
    private static ListTag binaryPaletteList(List<Tag> values) {
        int kind = values.getFirst().type();
        for (Tag tag : values) if (tag.type() != kind) {
            List<Tag> wrapped = values.stream().map(v -> v instanceof CompoundTag ? v : new CompoundTag(Map.of("", v))).toList();
            return new ListTag(10, wrapped);
        }
        return new ListTag(kind, values);
    }

    private static Tag unwrappedPaletteEntry(Tag value) {
        if (value instanceof CompoundTag compound && compound.children().size() == 1
                && compound.children().containsKey("")) return compound.children().get("");
        return value;
    }
}
