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

    public Optional<RuntimePalette> palette(RuntimePalette.Kind kind, Registry registry) {
        return palette(kind, registry, false);
    }

    /** Read-only sizing hint; wrong or missing tag types still reach the original decoder. */
    boolean usesGlobalDiskPalette(RuntimePalette.Kind kind) {
        return original.children().get(name(kind)) instanceof CompoundTag container
                && container.children().get("palette") instanceof ListTag palette
                && palette.elements().size() > (1 << kind.localMaxBits);
    }

    Optional<RuntimePalette> palette(RuntimePalette.Kind kind, Registry registry, boolean localOwned) {
        Tag encoded = original.children().get(name(kind));
        if (encoded == null) return Optional.empty();
        if (!(encoded instanceof CompoundTag container))
            throw new IllegalArgumentException("section " + name(kind) + " must be a compound");
        Tag paletteValue = container.children().get("palette");
        if (!(paletteValue instanceof ListTag palette))
            throw new IllegalArgumentException("section " + name(kind) + " has wrong palette type");
        int[] ids = palette.elements().stream().mapToInt(item -> {
            Tag value = unwrappedPaletteEntry(item);
            if (!validEntry(kind, value)) throw new IllegalArgumentException("wrong NBT tag in section palette");
            return registry.decode(value);
        }).toArray();
        Tag storage = container.children().get("data");
        if (storage != null && !(storage instanceof LongArrayTag))
            throw new IllegalArgumentException("section palette data must be a long array");
        long[] words = storage == null ? null : ((LongArrayTag) storage).value();
        return Optional.of(localOwned
                ? RuntimePalette.unpackLocalOwned(kind, registry.size(), ids, words)
                : RuntimePalette.unpack(kind, registry.size(), new RuntimePalette.DiskData(ids, words)));
    }

    public ChunkSectionNbt withPalette(RuntimePalette.Kind kind, Registry registry, RuntimePalette value) {
        Objects.requireNonNull(registry, "registry");
        if (value == null) return with(name(kind), null);
        if (value.kind() != kind || value.registrySize() != registry.size())
            throw new IllegalArgumentException("section palette and registry do not match");
        var packed = value.pack();
        List<Tag> names = new ArrayList<>();
        for (int id : packed.palette()) {
            Tag tag = registry.encode(id);
            if (!validEntry(kind, tag))
                throw new IllegalArgumentException("wrong NBT type for " + kind + " registry entry " + id);
            names.add(tag);
        }
        var fields = new LinkedHashMap<String, Tag>();
        long[] words = packed.data();
        if (words != null) fields.put("data", new LongArrayTag(words));
        fields.put("palette", binaryPaletteList(names));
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
        return Optional.of(NibbleLayer.fromOwnedBytes(bytes.value()));
    }

    public ChunkSectionNbt withLight(boolean sky, NibbleLayer layer) {
        return with(sky ? "SkyLight" : "BlockLight", layer == null ? null : new ByteArrayTag(layer.toBytes()));
    }

    private ChunkSectionNbt with(String key, Tag value) {
        var fields = new LinkedHashMap<>(original.children());
        if (value == null) fields.remove(key);
        else fields.put(key, value);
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
