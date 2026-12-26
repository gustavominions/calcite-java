package calcite.world;

// Port of pinned Calcite storage.poi, distributed under MIT.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Detached POI chunk data in production region format; no villager discovery or ticket simulation. */
public final class PoiChunkData {
    private PoiChunkData() {}

    public static final String BASE = "minecraft:";
    private static final Set<String> TYPES = Set.of("armorer", "butcher", "cartographer", "cleric", "farmer",
            "fisherman", "fletcher", "leatherworker", "librarian", "mason", "shepherd", "toolsmith", "weaponsmith",
            "home", "meeting", "beehive", "bee_nest", "nether_portal", "lodestone", "lightning_rod", "test_instance");
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9/_.-]*");

    public record Record(int x, int y, int z, String type, int freeTickets) {
        public Record {
            if (type == null || !type.startsWith(BASE) || !TYPES.contains(type.substring(BASE.length())))
                throw new IllegalArgumentException("expected canonical built-in POI ID");
        }
        int key() { return ((x & 15) << 8) | ((z & 15) << 4) | (y & 15); }
        String location() { return "BlockPos{x=" + x + ", y=" + y + ", z=" + z + "}"; }
    }

    public record Section(boolean valid, List<Record> records) {
        public Section {
            records = List.copyOf(records);
            if (records.size() > 4096) throw new IllegalArgumentException("a POI section can hold at most 4096 records");
        }
    }

    public record Chunk(int minSection, int sectionCount, Map<Integer,Section> sections) {
        public Chunk {
            checkSections(minSection, sectionCount);
            sections = Map.copyOf(sections);
            for (int y : sections.keySet()) {
                if (y < minSection || y >= minSection + sectionCount)
                    throw new IllegalArgumentException("POI section outside the declared world height");
            }
        }
    }

    public record Decoded(Chunk chunk, List<EntityChunkData.Diagnostic> diagnostics) {
        public Decoded { diagnostics = List.copyOf(diagnostics); }
    }

    public static Decoded readCurrent(int minSection, int sectionCount, CompoundTag root) {
        requireCurrent(root);
        return decode(minSection, sectionCount, root);
    }

    private static void requireCurrent(CompoundTag root) {
        if (root != null && ChunkSidecarNbt.version(root, -1) != MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("POI chunk needs its originating version or an explicit conversion");
    }

    static Decoded readOracle(int minSection, int sectionCount, CompoundTag root) {
        return decode(minSection, sectionCount, root == null ? null : upgrade(root, storedVersion(root)));
    }

    private static Decoded decode(int minSection, int sectionCount, CompoundTag root) {
        var loaded = load(minSection, sectionCount, root);
        var sections = new HashMap<Integer, Section>();
        loaded.sections.forEach((y, section) -> sections.put(y, new Section(section.valid, section.slots.writeOrder())));
        return new Decoded(new Chunk(minSection, sectionCount, sections), loaded.diagnostics);
    }

    static Map<Integer, Slots> editableCurrent(int minSection, int sectionCount, CompoundTag root) throws IOException {
        requireCurrent(root);
        var loaded = load(minSection, sectionCount, root);
        if (!loaded.diagnostics.isEmpty()) throw new IOException("invalid saved POI records");
        var sections = new HashMap<Integer, Slots>();
        for (var entry : loaded.sections.entrySet()) {
            if (!entry.getValue().valid) throw new IOException("unverified saved POI section");
            sections.put(entry.getKey(), entry.getValue().slots);
        }
        return sections;
    }

    // The storage owner needs the parsed table, not a reconstruction from
    // its serialized order: consistency refresh keeps its original capacity.
    record LoadedSection(boolean valid, Slots slots) {}
    record Loaded(Map<Integer, LoadedSection> sections, List<EntityChunkData.Diagnostic> diagnostics) {}
    static Loaded loadCurrent(int minSection, int sectionCount, CompoundTag root) {
        requireCurrent(root);
        return load(minSection, sectionCount, root);
    }

    private static Loaded load(int minSection, int sectionCount, CompoundTag root) {
        checkSections(minSection, sectionCount);
        var log = new ArrayList<EntityChunkData.Diagnostic>();
        var input = root != null && root.children().get("Sections") instanceof CompoundTag sections
                ? sections.children() : Map.<String, Tag>of();
        var partial = new Partial[sectionCount];
        for (int i = 0; i < sectionCount; i++) {
            Tag tag = input.get(Integer.toString(minSection + i));
            if (tag != null) partial[i] = parseSection(tag, log);
        }
        var decoded = new HashMap<Integer, LoadedSection>();
        // In the original, all codec diagnostics precede the registration warnings.
        for (int i = 0; i < sectionCount; i++) {
            if (partial[i] != null) {
                decoded.put(minSection + i, new LoadedSection(partial[i].valid, register(partial[i].records, log)));
            }
        }
        return new Loaded(decoded, log);
    }

    private static void checkSections(int minSection, int count) {
        if (count < 1 || minSection < -127 || (long) minSection + count > 127)
            throw new IllegalArgumentException("world POI sections must be inside Y -2032 to 2032");
    }

    public static int storedVersion(CompoundTag root) {
        return ChunkSidecarNbt.version(root, 1945);
    }

    /** Upgrades a detached POI root using its stored version, or 1945 when absent. */
    public static CompoundTag upgrade(CompoundTag root) {
        return upgrade(root, storedVersion(root));
    }

    /** Applies the on-disk POI fixes without discarding unrecognized root, section or record fields. */
    public static CompoundTag upgrade(CompoundTag root, int version) {
        if (version >= MinecraftProtocol.DATA_VERSION) return root;
        var fields = new HashMap<>(root.children());
        if (version < 1946) {
            var sections = new HashMap<String, Tag>();
            for (int i = 0; i < 16; i++) {
                String key = Integer.toString(i);
                Tag records = fields.remove(key);
                if (records != null) sections.put(key, new CompoundTag(Map.of("Records", records)));
            }
            fields.put("Sections", new CompoundTag(sections));
        }
        // Calx compares these three fix keys using signed 32-bit version arithmetic.
        int sourceKey = version * 10;
        for (int fix : new int[]{22090, 22180, 30970}) {
            if (fix <= sourceKey || !(fields.get("Sections") instanceof CompoundTag sections)) continue;
            var converted = new HashMap<String, Tag>();
            sections.children().forEach((key, value) -> converted.put(key, upgradeSection(value, fix)));
            fields.put("Sections", new CompoundTag(converted));
        }
        fields.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
        return new CompoundTag(fields);
    }

    private static Tag upgradeSection(Tag original, int fix) {
        if (!(original instanceof CompoundTag fields)) return original;
        var converted = new HashMap<String,Tag>(fields.children());
        if (fix == 22180) {
            converted.remove("Valid");
        } else if (converted.get("Records") instanceof ListTag old) {
            var records = new ArrayList<Tag>();
            for (Tag entry : ChunkSidecarNbt.elements(old)) {
                if (fix == 30970) {
                    if (!(entry instanceof CompoundTag c) || !(c.children().get("type") instanceof StringTag type)) continue;
                    if (type.value().equals(BASE + "unemployed") || type.value().equals(BASE + "nitwit")) continue;
                }
                if (fix == 22090 && entry instanceof CompoundTag c
                        && c.children().get("type") instanceof StringTag type
                        && (BASE + "bee_hive").equals(prefixed(type.value()))) {
                    var renamed = new HashMap<>(c.children());
                    renamed.put("type", new StringTag(BASE + "beehive"));
                    records.add(new CompoundTag(renamed));
                } else records.add(entry);
            }
            converted.put("Records", ChunkSidecarNbt.mixedList(records));
        }
        return new CompoundTag(converted);
    }

    private record Partial(boolean valid, List<Record> records) {}

    private static Partial parseSection(Tag tag, List<EntityChunkData.Diagnostic> log) {
        if (!(tag instanceof CompoundTag c)) {
            error(log, "Not a map: " + ChunkSidecarNbt.render(tag, false));
            return null;
        }
        Number valid = ChunkSidecarNbt.number(c.children().get("Valid"));
        Tag entries = c.children().get("Records");
        if (entries == null) {
            error(log, missing("Records", c));
            return null;
        }
        List<Tag> items = ChunkSidecarNbt.elements(entries);
        if (items == null) {
            error(log, "Not a list: " + ChunkSidecarNbt.render(entries, false));
            return null;
        }
        var records = new ArrayList<Record>();
        var errors = new ArrayDeque<String>();
        for (Tag item : items) {
            if (item instanceof CompoundTag fields) {
                Record record = parseRecord(fields, errors);
                if (record != null) records.add(record);
            } else errors.addFirst("Not a map: " + ChunkSidecarNbt.render(item, false));
        }
        if (!errors.isEmpty()) error(log, String.join("; ", errors));
        return new Partial(valid != null && valid.doubleValue() != 0, records);
    }

    private static Record parseRecord(CompoundTag tag, ArrayDeque<String> errors) {
        var fields = tag.children();
        String placeError = null;
        int[] xyz = null;
        if (fields.get("pos") == null) placeError = missing("pos", tag);
        else {
            var result = ChunkSidecarNbt.fixedInts(fields.get("pos"), 3);
            xyz = result.numbers();
            placeError = result.error();
        }
        String type = null;
        String typeError = null;
        if (fields.get("type") == null) typeError = missing("type", tag);
        else if (!(fields.get("type") instanceof StringTag named)) typeError = "Not a string";
        else {
            try { type = type(named.value()); }
            catch (IllegalArgumentException ex) { typeError = ex.getMessage(); }
        }
        Tag free = fields.get("free_tickets");
        Number tickets = ChunkSidecarNbt.number(free);
        // DataFixerUpper combines record fields in reverse order.
        var problems = new ArrayList<String>(3);
        if (free != null && tickets == null) problems.add("Not a number");
        if (typeError != null) problems.add(typeError);
        if (placeError != null) problems.add(placeError);
        if (!problems.isEmpty()) errors.addFirst(String.join("; ", problems));
        return xyz == null || type == null ? null : new Record(xyz[0], xyz[1], xyz[2], type, tickets == null ? 0 : tickets.intValue());
    }

    private static String missing(String field, CompoundTag tag) {
        return "No key " + field + " in MapLike[" + ChunkSidecarNbt.render(tag, false) + "]";
    }

    private static void error(List<EntityChunkData.Diagnostic> log, String message) {
        log.add(new EntityChunkData.Diagnostic(2, message));
    }

    private static String prefixed(String raw) {
        int colon = raw.indexOf(':');
        return colon < 0 ? BASE + raw : colon == 0 ? BASE + raw.substring(1) : raw;
    }

    private static String type(String raw) {
        String id = prefixed(raw);
        int colon = id.indexOf(':');
        String namespace = id.substring(0, colon), path = id.substring(colon + 1);
        if (namespace.equals("..") || !NAMESPACE.matcher(namespace).matches())
            throw new IllegalArgumentException("Not a valid resource location: " + raw + " "
                    + escaped("Non [a-z0-9_.-] character in namespace of identifier: " + id));
        if (!PATH.matcher(path).matches())
            throw new IllegalArgumentException("Not a valid resource location: " + raw + " "
                    + escaped("Non [a-z0-9/._-] character in path of location: " + id));
        if (!namespace.equals("minecraft") || !TYPES.contains(path))
            throw new IllegalArgumentException("Failed to get element " + id + " from registry minecraft:point_of_interest_type");
        return id;
    }

    private static String escaped(String value) {
        var out = new StringBuilder();
        String hex = "0123456789ABCDEF";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\r' -> out.append("\\r");
                case '\n' -> out.append("\\n");
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\f' -> out.append("\\f");
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                default -> {
                    if (c < 32 || c > 127) {
                        out.append("\\u");
                        for (int j = 12; j >= 0; j -= 4) out.append(hex.charAt((c >> j) & 15));
                    } else out.append(c);
                }
            }
        }
        return out.toString();
    }

    public static CompoundTag writeCurrent(Chunk chunk) {
        var sections = new HashMap<String,Tag>();
        for (int y = chunk.minSection; y < chunk.minSection + chunk.sectionCount; y++) {
            Section section = chunk.sections.get(y);
            if (section == null) continue;
            var fields = new HashMap<String,Tag>();
            if (section.valid) fields.put("Valid", new ByteTag((byte) 1));
            var records = new ArrayList<Tag>();
            for (Record record : section.records) {
                var tags = new HashMap<String,Tag>();
                tags.put("pos", new IntArrayTag(new int[]{record.x, record.y, record.z}));
                tags.put("type", new StringTag(record.type));
                if (record.freeTickets != 0) tags.put("free_tickets", new IntTag(record.freeTickets));
                records.add(new CompoundTag(tags));
            }
            fields.put("Records", ChunkSidecarNbt.mixedList(records));
            sections.put(Integer.toString(y), new CompoundTag(fields));
        }
        var root = new HashMap<String,Tag>();
        root.put("Sections", new CompoundTag(sections));
        root.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
        return new CompoundTag(root);
    }

    private static Slots register(List<Record> incoming, List<EntityChunkData.Diagnostic> log) {
        var table = new Slots();
        for (Record record : incoming) table.add(record, log);
        return table;
    }

    static Section generatedSection(List<Record> records) throws IOException {
        // SectionPos.blocksInside visits x, then y, then z before registering the points.
        var scan = new ArrayList<>(records);
        scan.sort(Comparator.comparingInt(Record::z).thenComparingInt(Record::y).thenComparingInt(Record::x));
        var placed = register(scan, new ArrayList<>()).writeOrder();
        if (placed.size() != scan.size()) throw new IOException("duplicate generated POI position");
        return new Section(true, placed);
    }

    /** Fastutil short-key table ordering, including the special zero slot and rehash direction. */
    static final class Slots {
        private static final int MIN_SIZE = 32;
        private Record[] table;
        private Record zero;
        private int size;

        Slots() {this(MIN_SIZE);}
        private Slots(int capacity) {table=new Record[capacity];}
        /** Native PoiSection.refresh clears, but does not shrink the table. */
        Slots emptyAtCapacity() {return new Slots(table.length);}

        private static int home(int key, int mask) {
            int hash = key * 0x9e3779b9;
            return (hash ^ (hash >>> 16)) & mask;
        }

        private static int slot(Record[] table, int key) {
            int mask = table.length - 1;
            int at = home(key, mask);
            while (table[at] != null && table[at].key() != key) at = (at + 1) & mask;
            return at;
        }

        void add(Record record, List<EntityChunkData.Diagnostic> log) {
            int key = record.key();
            int at = key == 0 ? -1 : slot(table, key);
            Record old = at < 0 ? zero : table[at];
            if (old != null) {
                if (old.type.equals(record.type)) return;
                error(log, "POI data mismatch: already registered at " + record.location());
            }
            put(at, record);
            if (old == null) growIfNeeded();
        }

        void putNew(Record record) {
            int at = record.key() == 0 ? -1 : slot(table, record.key());
            if ((at < 0 ? zero : table[at]) != null) throw new IllegalArgumentException("POI position already occupied");
            put(at, record);
            growIfNeeded();
        }

        private void put(int at, Record record) {
            if (at < 0) zero = record; else table[at] = record;
        }

        private void growIfNeeded() {
            if (size++ >= table.length * 3 / 4) rehash(table.length * 2);
        }

        Record get(int key) { return key == 0 ? zero : table[slot(table, key)]; }

        void remove(int key) {
            if (key == 0) {
                if (zero == null) return;
                zero = null;
            } else {
                int hole = slot(table, key);
                if (table[hole] == null) return;
                int mask = table.length - 1;
                for (int next = (hole + 1) & mask; table[next] != null; next = (next + 1) & mask) {
                    int home = home(table[next].key(), mask);
                    if (((hole - home) & mask) < ((next - home) & mask)) {
                        table[hole] = table[next];
                        hole = next;
                    }
                }
                table[hole] = null;
            }
            if (--size < table.length * 3 / 16 && table.length > MIN_SIZE) rehash(table.length / 2);
        }

        private void rehash(int length) {
            var out = new Record[length];
            for (int i = table.length - 1; i >= 0; i--) {
                Record old = table[i];
                if (old != null) out[slot(out, old.key())] = old;
            }
            table = out;
        }

        List<Record> writeOrder() {
            var out = new ArrayList<Record>(size);
            if (zero != null) out.add(zero);
            for (Record record : table) if (record != null) out.add(record);
            return List.copyOf(out);
        }
    }
}
