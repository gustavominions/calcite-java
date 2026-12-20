package calcite.wire;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32C;

/** Stock item enchantment maps, including maps with multiple enchantments. */
public final class StockItemEnchantments {
    private static final StockEnchantmentRegistry REGISTRY = StockEnchantmentRegistry.builtin();
    private StockItemEnchantments() {}

    /** Registry IDs in insertion order, with the level range accepted by the persistent codec. */
    public record Levels(Map<Integer, Integer> entries) implements ScalarItemStacks.Value {
        public Levels {
            var copy = new LinkedHashMap<Integer, Integer>();
            entries.forEach((id, level) -> {
                Objects.requireNonNull(id); Objects.requireNonNull(level);
                if (id < 0 || id >= REGISTRY.size() || level < 1 || level > 255)
                    throw new IllegalArgumentException("invalid stock enchantment level");
                copy.put(id, level);
            });
            entries = Collections.unmodifiableMap(copy);
        }
    }

    public static Levels readSaved(CompoundTag tag) throws ProtocolException {
        var levels = new LinkedHashMap<Integer, Integer>();
        for (var entry : tag.children().entrySet()) {
            String name = entry.getKey();
            int id = REGISTRY.index(name.indexOf(':') < 0 ? "minecraft:" + name : name);
            if (id < 0 || !(entry.getValue() instanceof IntTag level) || level.value() < 1 || level.value() > 255)
                throw new ProtocolException("invalid stock enchantment entry");
            levels.put(id, level.value());
        }
        return new Levels(levels);
    }

    public static CompoundTag saved(Levels levels) {
        return saved(levels, false);
    }

    public static CompoundTag saved(Levels levels, boolean detached) {
        Map<String, NbtCodec.Tag> fields = detached ? new HashMap<>(16) : new LinkedHashMap<>();
        levels.entries().forEach((id, level) -> fields.put(REGISTRY.name(id), new IntTag(level)));
        return new CompoundTag(fields);
    }

    /** Reads the component value only, after its patch type ID. */
    public static Levels readWire(PacketReader reader) throws ProtocolException {
        return readWire(reader, false);
    }

    static Levels readWire(PacketReader reader, boolean detached) throws ProtocolException {
        int size;
        if (detached) {
            size = StockItemWireDiagnostic.varInt(reader);
            if (size < 0) throw StockItemWireDiagnostic.failure(
                    "java.lang.IllegalArgumentException: The expected number of elements must be nonnegative");
            if (size > REGISTRY.size()) throw new ProtocolException("stock enchantment map outside bounds");
        } else size = reader.count(REGISTRY.size());
        var entries = new LinkedHashMap<Integer, Integer>();
        for (int i = 0; i < size; i++) {
            int id = detached ? StockItemWireDiagnostic.varInt(reader) : reader.varInt();
            if (detached && (id < 0 || id >= REGISTRY.size()))
                throw StockItemWireDiagnostic.unknownId(id);
            int level = detached ? StockItemWireDiagnostic.varInt(reader) : reader.varInt();
            if (id < 0 || id >= REGISTRY.size() || level < 1 || level > 255)
                throw new ProtocolException("invalid stock enchantment entry");
            entries.put(id, level);
        }
        return new Levels(entries);
    }

    public static void writeWire(PacketWriter writer, Levels levels) {
        writer.varInt(levels.entries().size());
        levels.entries().forEach((id, level) -> writer.varInt(id).varInt(level));
    }

    /** HashOps.CRC32C map hash, independent of map iteration order. */
    public static int hash(Levels levels) {
        record Pair(int key, int value) {}
        var pairs = new ArrayList<Pair>();
        levels.entries().forEach((id, level) -> pairs.add(new Pair(stringHash(REGISTRY.name(id)), intHash(level))));
        pairs.sort((a, b) -> {
            int k = Integer.compareUnsigned(a.key(), b.key());
            return k != 0 ? k : Integer.compareUnsigned(a.value(), b.value());
        });
        var hash = new CRC32C();
        hash.update(2);
        for (Pair p : pairs) { littleInt(hash, p.key()); littleInt(hash, p.value()); }
        hash.update(3);
        return (int)hash.getValue();
    }

    private static int stringHash(String text) {
        var hash = new CRC32C();
        hash.update(12); littleInt(hash, text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            hash.update(c & 255); hash.update(c >>> 8);
        }
        return (int)hash.getValue();
    }

    private static int intHash(int value) {
        var hash = new CRC32C();
        hash.update(8); littleInt(hash, value);
        return (int)hash.getValue();
    }

    private static void littleInt(CRC32C hash, int value) {
        for (int i = 0; i < 4; i++) hash.update((value >>> (8 * i)) & 255);
    }
}
