package calcite.plugin;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/** Ordered section slots and opaque metadata in the original negotiated storage payload. */
public final class CalciteV1StorageSections {
    public static final int MAX_SECTION_PAYLOAD = (16 << 20) - 63;
    private static final int MAX_PROVIDER_REPLY_PAYLOAD = 16 << 20;
    private static final int CLEAR = -1;
    private static final List<String> BEFORE_SECTIONS = List.of("zPos", "calcite:provider_biomes", "block_entities",
            "yPos", "LastUpdate", "structures", "InhabitedTime", "xPos", "blending_data", "Heightmaps");
    private static final List<String> AFTER_SECTIONS = List.of("isLightOn", "retrogen", "entities", "UpgradeData",
            "block_ticks", "PostProcessing", "DataVersion", "fluid_ticks", "status");

    private CalciteV1StorageSections() {}

    public record Value(byte[] bytes) {
        public Value { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public boolean equals(Object other) {
            return other instanceof Value value && Arrays.equals(bytes, value.bytes);
        }
        @Override public int hashCode() { return Arrays.hashCode(bytes); }
    }

    /** Empty optional means clear; a present zero-length value is not a clear. */
    public record Section(int slot, Optional<Value> value) {
        public Section { Objects.requireNonNull(value); }
    }

    public record Metadata(String key, Optional<Value> value) {
        public Metadata { Objects.requireNonNull(key); Objects.requireNonNull(value); }
    }

    /** Java signed integers carry the original unsigned revision and slot bits. */
    public record Entry(long base, long revision, boolean snapshot, List<Section> sections, List<Metadata> metadata) {
        public Entry {
            sections = List.copyOf(sections);
            metadata = List.copyOf(metadata);
        }

        public long encodedSize() {
            long size = 24;
            for (var section : sections) size += 8L + valueSize(section.value());
            for (var field : metadata) size += 8L + utf8(field.key()).length + valueSize(field.value());
            return size;
        }

        private void validate() {
            if (Long.compareUnsigned(revision, base) <= 0 || (base == 0 && !snapshot))
                throw invalid("invalid section revisions");
            var slots = new HashSet<Integer>();
            for (var section : sections) {
                if (!slots.add(section.slot())) throw invalid("duplicate section slot");
                validateValue(section.value(), snapshot);
            }
            var fields = new HashSet<String>();
            for (var field : metadata) {
                if (utf8(field.key()).length == 0 || !fields.add(field.key()))
                    throw invalid("invalid or duplicate metadata key");
                validateValue(field.value(), snapshot);
            }
        }

        public byte[] encode() {
            validate();
            if (encodedSize() > Integer.MAX_VALUE - 8L) throw invalid("section entry exceeds Java array size");
            var out = new Writer();
            out.i64(base);
            out.i64(revision);
            out.i32(sections.size());
            for (var section : sections) {
                out.i32(section.slot());
                out.value(section.value());
            }
            out.i32(metadata.size());
            for (var field : metadata) {
                out.blob(utf8(field.key()));
                out.value(field.value());
            }
            return out.bytes.toByteArray();
        }

        public boolean matches(State state) {
            if (state.revision != revision) return false;
            if (snapshot && (state.sections.size() != sections.size() || state.metadata.size() != metadata.size()))
                return false;
            for (var section : sections)
                if (!Objects.equals(state.sections.get(section.slot()), section.value().orElse(null))) return false;
            for (var field : metadata)
                if (!Objects.equals(state.metadata.get(field.key()), field.value().orElse(null))) return false;
            return true;
        }

        public boolean replacesDelta(Entry delta) {
            if (!snapshot || delta.snapshot || base != delta.base || revision != delta.revision) return false;
            var state = new State(base, Map.of(), Map.of());
            state.apply(this);
            return delta.matches(state);
        }
    }

    public enum Result { APPLIED, ALREADY_APPLIED, CONFLICT }

    /** State belongs to one storage instance; the caller serializes changes as in the original. */
    public static final class State {
        private long revision;
        private final Map<Integer, Value> sections;
        private final Map<String, Value> metadata;

        public State() { this(0, Map.of(), Map.of()); }

        public State(long revision, Map<Integer, Value> sections, Map<String, Value> metadata) {
            this.revision = revision;
            this.sections = new HashMap<>(Map.copyOf(sections));
            this.metadata = new HashMap<>(Map.copyOf(metadata));
        }

        public long revision() { return revision; }
        public Map<Integer, Value> sections() { return Map.copyOf(sections); }
        public Map<String, Value> metadata() { return Map.copyOf(metadata); }

        public Entry change(State desired, long next, boolean snapshot) {
            boolean full = snapshot || revision == 0;
            var sectionChanges = new ArrayList<Section>();
            var metadataChanges = new ArrayList<Metadata>();
            desired.sections.forEach((slot, value) -> {
                if (full || !value.equals(sections.get(slot)))
                    sectionChanges.add(new Section(slot, Optional.of(value)));
            });
            desired.metadata.forEach((key, value) -> {
                if (full || !value.equals(metadata.get(key)))
                    metadataChanges.add(new Metadata(key, Optional.of(value)));
            });
            if (!full) {
                for (int slot : sections.keySet())
                    if (!desired.sections.containsKey(slot)) sectionChanges.add(new Section(slot, Optional.empty()));
                for (String key : metadata.keySet())
                    if (!desired.metadata.containsKey(key)) metadataChanges.add(new Metadata(key, Optional.empty()));
            }
            sectionChanges.sort((a, b) -> Integer.compareUnsigned(a.slot(), b.slot()));
            metadataChanges.sort((a, b) -> Arrays.compareUnsigned(utf8(a.key()), utf8(b.key())));
            var entry = new Entry(revision, next, full, sectionChanges, metadataChanges);
            entry.validate();
            return entry;
        }

        public byte[] encodeSnapshot() {
            var snapshot = new State().change(this, revision == 0 ? 1 : revision, true);
            if (snapshot.encodedSize() > MAX_SECTION_PAYLOAD) throw invalid("section snapshot is too large");
            return snapshot.encode();
        }

        public Result apply(Entry entry) {
            entry.validate();
            if (entry.revision == revision) return Result.ALREADY_APPLIED;
            if (entry.base != revision) return Result.CONFLICT;
            if (entry.snapshot) {
                sections.clear();
                metadata.clear();
            }
            for (var section : entry.sections) update(sections, section.slot(), section.value());
            for (var field : entry.metadata) update(metadata, field.key(), field.value());
            revision = entry.revision;
            return Result.APPLIED;
        }
    }

    public static Entry decode(byte[] bytes, boolean snapshot) {
        if (bytes.length < 16) throw invalid("truncated section revisions");
        var in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        long base = in.getLong(), revision = in.getLong();
        var sections = new ArrayList<Section>();
        long count = Integer.toUnsignedLong(word(in));
        for (long i = 0; i < count; i++) sections.add(new Section(word(in), value(in)));
        var metadata = new ArrayList<Metadata>();
        count = Integer.toUnsignedLong(word(in));
        for (long i = 0; i < count; i++) {
            var raw = value(in).orElseThrow(() -> invalid("a metadata key cannot be cleared"));
            String key;
            try {
                key = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw.bytes)).toString();
            } catch (CharacterCodingException malformed) {
                throw invalid("a metadata key is not UTF-8");
            }
            metadata.add(new Metadata(key, value(in)));
        }
        if (in.hasRemaining()) throw invalid("trailing bytes in section entry");
        var entry = new Entry(base, revision, snapshot, sections, metadata);
        entry.validate();
        return entry;
    }

    public static State readSnapshot(byte[] bytes) {
        Entry entry = decode(bytes, true);
        if (entry.base != 0) throw invalid("a read snapshot cannot name a base");
        var state = new State();
        state.apply(entry);
        return state;
    }

    /** Validates both the section payload and the provider's outer revision echo. */
    public static State readProviderSnapshot(CalciteV1StorageWire.Found reply) {
        byte[] payload = reply.nbt();
        if (payload.length > MAX_PROVIDER_REPLY_PAYLOAD) throw invalid("section snapshot is too large");
        State state = readSnapshot(payload);
        if (!wireRevision(state.revision()).equals(reply.revision()))
            throw invalid("section snapshot has a mismatched revision");
        return state;
    }

    // The original storage.chunk join writes the field and section fragments without reparsing them.
    static Value joinChunkSections(State state) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{10, 0, 0});
        for (String key : BEFORE_SECTIONS) append(out, state.metadata.get(key));
        out.writeBytes(new byte[]{9, 0, 8, 's', 'e', 'c', 't', 'i', 'o', 'n', 's'});
        out.write(state.sections.isEmpty() ? 0 : 10);
        int count = state.sections.size();
        for (int shift = 24; shift >= 0; shift -= 8) out.write(count >>> shift);
        state.sections.keySet().stream().sorted(Integer::compareUnsigned)
                .forEach(slot -> append(out, state.sections.get(slot)));
        for (String key : AFTER_SECTIONS) append(out, state.metadata.get(key));
        state.metadata.keySet().stream()
                .filter(key -> !BEFORE_SECTIONS.contains(key) && !AFTER_SECTIONS.contains(key))
                .sorted((a, b) -> Arrays.compareUnsigned(utf8(a), utf8(b)))
                .forEach(key -> append(out, state.metadata.get(key)));
        out.write(0);
        return new Value(out.toByteArray());
    }

    private static void append(ByteArrayOutputStream out, Value value) {
        if (value != null) out.writeBytes(value.bytes);
    }

    public static CalciteV1StorageWire.Revision wireRevision(long revision) {
        return new CalciteV1StorageWire.Revision(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(revision).array());
    }

    public static OptionalLong sectionRevision(CalciteV1StorageWire.Revision wire) {
        var in = ByteBuffer.wrap(wire.bytes()).order(ByteOrder.LITTLE_ENDIAN);
        long revision = in.getLong();
        return revision == 0 || in.getLong() != 0 ? OptionalLong.empty() : OptionalLong.of(revision);
    }

    private static <K> void update(Map<K, Value> map, K key, Optional<Value> value) {
        if (value.isPresent()) map.put(key, value.get());
        else map.remove(key);
    }

    private static void validateValue(Optional<Value> value, boolean snapshot) {
        if (value.isEmpty() && snapshot) throw invalid("a section snapshot cannot contain clears");
    }

    private static int valueSize(Optional<Value> value) { return value.map(v -> v.bytes.length).orElse(0); }

    private static ByteBuffer utf8Buffer(String text) {
        try {
            return StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
        } catch (CharacterCodingException malformed) {
            throw invalid("a metadata key is not UTF-8");
        }
    }

    private static byte[] utf8(String text) {
        ByteBuffer raw = utf8Buffer(text);
        byte[] bytes = new byte[raw.remaining()];
        raw.get(bytes);
        return bytes;
    }

    private static int word(ByteBuffer in) {
        if (in.remaining() < Integer.BYTES) throw invalid("truncated section word");
        return in.getInt();
    }

    private static Optional<Value> value(ByteBuffer in) {
        int size = word(in);
        if (size == CLEAR) return Optional.empty();
        if (Integer.compareUnsigned(size, in.remaining()) > 0) throw invalid("truncated section value");
        byte[] bytes = new byte[size];
        in.get(bytes);
        return Optional.of(new Value(bytes));
    }

    private static IllegalArgumentException invalid(String why) { return new IllegalArgumentException(why); }

    private static final class Writer {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        void i32(int value) {
            for (int shift = 0; shift < Integer.SIZE; shift += Byte.SIZE) bytes.write(value >>> shift);
        }
        void i64(long value) {
            for (int shift = 0; shift < Long.SIZE; shift += Byte.SIZE) bytes.write((int) (value >>> shift));
        }
        void blob(byte[] value) {
            i32(value.length);
            bytes.writeBytes(value);
        }
        void value(Optional<Value> value) {
            if (value.isPresent()) blob(value.get().bytes);
            else i32(CLEAR);
        }
    }
}
