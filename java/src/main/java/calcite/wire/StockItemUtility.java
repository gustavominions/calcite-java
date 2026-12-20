package calcite.wire;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Detached item presentation and navigation data. */
public final class StockItemUtility {
    private StockItemUtility() {}

    public static final int MAX_ENTRIES = 64;
    private static final Limits DEBUG_READ = new Limits(1, MAX_ENTRIES + 1, 12 << 10, MAX_ENTRIES);

    public record Target(String dimension, BlockPos position) {
        public Target {
            if (!ScalarItemStacks.stockModelId(dimension)) throw new IllegalArgumentException("invalid lodestone dimension");
            Objects.requireNonNull(position);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("dimension", new StringTag(dimension));
            fields.put("pos", new IntArrayTag(new int[]{position.x(), position.y(), position.z()}));
            return new CompoundTag(fields);
        }
    }
    public record Lodestone(Target target, boolean tracked) implements ScalarItemStacks.Value {
        static Lodestone read(PacketReader r) throws ProtocolException {
            Target target = null;
            if (r.bool()) {
                var id = r.string(256);
                if (!ScalarItemStacks.stockModelId(id)) throw new ProtocolException("invalid stock lodestone dimension");
                target = new Target(id, BlockPos.unpack(r.i64()));
            }
            return new Lodestone(target, r.bool());
        }
        void write(PacketWriter w) {
            w.bool(target != null);
            if (target != null) w.string(target.dimension(), 256).i64(target.position().pack());
            w.bool(tracked);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            if (target != null) fields.put("target", target.saved());
            if (!tracked) fields.put("tracked", new ByteTag((byte)0));
            return new CompoundTag(fields);
        }
    }

    public static int componentId(String id) { return ComponentTypes.IDS.getOrDefault(id, -1); }
    private static final class ComponentTypes {
        static final List<String> NAMES = stockRegistry("R	11	123	data_component_type", 123);
        static final Map<String,Integer> IDS = ids();
        private static Map<String,Integer> ids() {
            var ids = new HashMap<String,Integer>();
            for (int i = 0; i < NAMES.size(); ++i) ids.put(NAMES.get(i), i);
            return Map.copyOf(ids);
        }
    }

    static List<String> stockRegistry(String header, int count) {
        try (var input = StockItemUtility.class.getResourceAsStream("/calcite/runtime/stock-builtin-registries-26.4.1.txt");
             var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.US_ASCII))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (!line.equals(header)) continue;
                var names = new ArrayList<String>(count);
                while (names.size() < count) {
                    String name = reader.readLine();
                    if (name == null || !ScalarItemStacks.stockModelId(name) || names.contains(name))
                        throw new IOException("invalid stock registry entry");
                    names.add(name);
                }
                return List.copyOf(names);
            }
            throw new IOException("missing pinned stock registry");
        } catch (IOException invalid) {
            throw new IllegalStateException("cannot load stock registry " + header, invalid);
        }
    }

    public record Tooltip(boolean splitLines, boolean hidden, List<Integer> hiddenComponents) implements ScalarItemStacks.Value {
        public static final int MAX_HIDDEN = 256;
        public static final Tooltip DEFAULT = new Tooltip(true, false, List.of());
        public Tooltip {
            if (hiddenComponents.size() > MAX_HIDDEN
                    || hiddenComponents.stream().anyMatch(i -> i < 0 || i >= ComponentTypes.NAMES.size()))
                throw new IllegalArgumentException("stock tooltip component IDs outside bounds");
            hiddenComponents = List.copyOf(new LinkedHashSet<>(hiddenComponents));
        }
        public List<String> names() { return hiddenComponents.stream().map(ComponentTypes.NAMES::get).toList(); }
        static Tooltip read(PacketReader r) throws ProtocolException {
            try {
                boolean split = r.bool(), hidden = r.bool();
                int count = r.varInt();
                if (count < 0) throw StockItemWireDiagnostic.failure(
                        "java.lang.IllegalArgumentException: The expected number of elements must be nonnegative");
                if (count > MAX_HIDDEN) throw new ProtocolException("stock tooltip component count outside bounds");
                var ids = new ArrayList<Integer>(count);
                for (int i = 0; i < count; i++) {
                    int id = r.varInt();
                    if (id < 0 || id >= ComponentTypes.NAMES.size()) throw StockItemWireDiagnostic.failure(
                            "java.lang.IllegalArgumentException: No value with id " + id);
                    ids.add(id);
                }
                return new Tooltip(split, hidden, ids);
            } catch (ProtocolException invalid) {
                if (r.remaining() == 0 && invalid.getMessage().startsWith("Not enough bytes in buffer")) {
                    int at = r.position();
                    throw StockItemWireDiagnostic.failure("java.lang.IndexOutOfBoundsException: readerIndex("
                            + at + ") + length(1) exceeds writerIndex(" + at + "): UnpooledHeapByteBuf(ridx: "
                            + at + ", widx: " + at + ", cap: " + at + "/" + at + ")");
                }
                throw invalid;
            }
        }
        void write(PacketWriter w) {
            w.bool(splitLines).bool(hidden).varInt(hiddenComponents.size());
            hiddenComponents.forEach(w::varInt);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            if (!splitLines) fields.put("split_lines", new ByteTag((byte)0));
            if (hidden) fields.put("hide_tooltip", new ByteTag((byte)1));
            if (!hiddenComponents.isEmpty()) fields.put("hidden_components",
                    new ListTag(8, names().stream().map(s -> (Tag) new StringTag(s)).toList()));
            return new CompoundTag(fields);
        }
    }

    public record DebugProperties(Map<String,String> entries) implements ScalarItemStacks.Value {
        public static final DebugProperties EMPTY = new DebugProperties(Map.of());
        public DebugProperties {
            if (entries.size() > MAX_ENTRIES) throw new IllegalArgumentException("too many stock debug selections");
            var copy = new HashMap<String,String>();
            for (var e : entries.entrySet()) {
                if (VanillaWorldRegistries.v26_4_1().blockPropertyStatus(e.getKey(), e.getValue()) != 1)
                    throw new IllegalArgumentException("invalid stock debug selection");
                copy.put(e.getKey(), e.getValue());
            }
            entries = Collections.unmodifiableMap(copy);
        }
        static DebugProperties read(PacketReader r) throws ProtocolException {
            try {
                var tag = NbtCodec.readNetwork(r, DEBUG_READ);
                if (tag instanceof CompoundTag compound) {
                    var fields = new HashMap<String,String>();
                    for (var e : compound.children().entrySet()) {
                        if (!(e.getValue() instanceof StringTag property))
                            throw new ProtocolException("debug item property must be a string");
                        fields.put(e.getKey(), property.value());
                    }
                    return new DebugProperties(fields);
                }
            } catch (IOException | IllegalArgumentException invalid) {
                throw new ProtocolException("invalid stock debug selections");
            }
            throw new ProtocolException("stock debug selections require a compound");
        }
        void write(PacketWriter w) throws ProtocolException {
            try { w.raw(NbtCodec.writeNetwork(saved())); }
            catch (IOException invalid) { throw new ProtocolException("cannot write stock debug selections"); }
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            entries.forEach((block, property) -> fields.put(block, new StringTag(property)));
            return new CompoundTag(fields);
        }
    }
}
