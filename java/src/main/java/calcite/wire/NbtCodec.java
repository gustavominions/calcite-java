package calcite.wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Network (unnamed root) and named-root binary NBT. Not an SNBT parser. */
public final class NbtCodec {
    private NbtCodec() {}

    public record Limits(int depth, int tags, int bytes, int collectionLength) {
        public Limits {
            if (depth < 1 || depth > 128 || tags < 1 || bytes < 1 || collectionLength < 1) {
                throw new IllegalArgumentException("invalid NBT limits");
            }
        }
    }
    public static final Limits DEFAULT_LIMITS = new Limits(64, 65_536, 8 * 1024 * 1024, 1_048_576);

    public sealed interface Tag permits End, ByteTag, ShortTag, IntTag, LongTag, FloatTag, DoubleTag,
            ByteArrayTag, StringTag, ListTag, CompoundTag, IntArrayTag, LongArrayTag {
        int type();
    }

    public enum End implements Tag { INSTANCE; public int type() { return 0; } }
    public record ByteTag(byte value) implements Tag { public int type() { return 1; } }
    public record ShortTag(short value) implements Tag { public int type() { return 2; } }
    public record IntTag(int value) implements Tag { public int type() { return 3; } }
    public record LongTag(long value) implements Tag { public int type() { return 4; } }
    public record FloatTag(float value) implements Tag { public int type() { return 5; } }
    public record DoubleTag(double value) implements Tag { public int type() { return 6; } }

    public record ByteArrayTag(byte[] value) implements Tag {
        public ByteArrayTag { value = value.clone(); }
        @Override public byte[] value() { return value.clone(); }
        public int type() { return 7; }
        @Override public boolean equals(Object o) { return o instanceof ByteArrayTag a && java.util.Arrays.equals(value, a.value); }
        @Override public int hashCode() { return java.util.Arrays.hashCode(value); }
    }

    public record StringTag(String value) implements Tag {
        public StringTag { Objects.requireNonNull(value); }
        public int type() { return 8; }
    }

    public record ListTag(int elementType, List<Tag> elements) implements Tag {
        public ListTag {
            elements = List.copyOf(elements);
            if (elementType < 0 || elementType > 12 || (elementType == 0 && !elements.isEmpty())
                    || elements.stream().anyMatch(e -> e.type() != elementType)) {
                throw new IllegalArgumentException("invalid list element types");
            }
        }
        public int type() { return 9; }
    }

    public record CompoundTag(Map<String, Tag> children) implements Tag {
        public CompoundTag {
            if (children instanceof ParsedCompoundMap parsed) {
                children = Collections.unmodifiableMap(parsed.entries);
            } else {
                var copy = new LinkedHashMap<String, Tag>();
                for (var e : children.entrySet()) {
                    Tag child = Objects.requireNonNull(e.getValue());
                    if (child == End.INSTANCE) throw new IllegalArgumentException("End is not a compound value");
                    copy.put(Objects.requireNonNull(e.getKey()), child);
                }
                children = Collections.unmodifiableMap(copy);
            }
        }
        public int type() { return 10; }
    }

    /** Consumes the validated map owned solely by the binary reader. */
    private static final class ParsedCompoundMap extends AbstractMap<String, Tag> {
        private final LinkedHashMap<String, Tag> entries;

        ParsedCompoundMap(LinkedHashMap<String, Tag> owned) { entries = owned; }

        @Override public Set<Entry<String, Tag>> entrySet() { return entries.entrySet(); }
    }

    public record IntArrayTag(int[] value) implements Tag {
        public IntArrayTag { value = value.clone(); }
        @Override public int[] value() { return value.clone(); }
        public int type() { return 11; }
        @Override public boolean equals(Object o) { return o instanceof IntArrayTag a && java.util.Arrays.equals(value, a.value); }
        @Override public int hashCode() { return java.util.Arrays.hashCode(value); }
    }

    public record LongArrayTag(long[] value) implements Tag {
        public LongArrayTag { value = value.clone(); }
        @Override public long[] value() { return value.clone(); }
        public int type() { return 12; }
        @Override public boolean equals(Object o) { return o instanceof LongArrayTag a && java.util.Arrays.equals(value, a.value); }
        @Override public int hashCode() { return java.util.Arrays.hashCode(value); }
    }

    public record Named(String name, Tag tag) {
        public Named { Objects.requireNonNull(name); Objects.requireNonNull(tag); }
    }

    /** One reusable JDK modified-UTF decoder per named document. */
    private static final class UtfScratch extends ByteArrayInputStream {
        private final DataInputStream decoder = new DataInputStream(this);

        UtfScratch() { super(new byte[64]); }

        String read(PacketReader reader, int length) throws IOException {
            int size = length + 2;
            if (size > buf.length) buf = new byte[Math.max(size, buf.length * 2)];
            buf[0] = (byte) (length >>> 8);
            buf[1] = (byte) length;
            reader.readInto(buf, 2, length);
            // DataInputStream.readUTF accepts each single-byte code unit, including
            // an unescaped NUL. Anything with the high bit set still uses its decoder.
            int ascii = 2;
            while (ascii < size && buf[ascii] >= 0) ascii++;
            if (ascii == size) return new String(buf, 2, length, StandardCharsets.ISO_8859_1);
            pos = 0;
            count = size;
            // Use precisely the same decoding and malformed-input handling as readUTF().
            return decoder.readUTF();
        }
    }

    private static final class ReadBudget {
        private final PacketReader reader;
        private final Limits limits;
        private final int start;
        private int tags;
        private final UtfScratch utfScratch;
        private ReadBudget(PacketReader reader, Limits limits, boolean reuseUtf) {
            this.reader = reader;
            this.limits = limits;
            start = reader.position();
            utfScratch = reuseUtf ? new UtfScratch() : null;
        }
        private void checkBytes(int allowance) throws ProtocolException {
            if (allowance > reader.remaining() || (long) reader.position() - start + allowance > limits.bytes()) {
                throw new ProtocolException("NBT exceeds available bytes or configured byte budget");
            }
        }
        private void tag(int depth) throws ProtocolException {
            if (depth > limits.depth() || ++tags > limits.tags()) throw new ProtocolException("NBT tag or depth budget exceeded");
        }
        private int count(int elementBytes) throws ProtocolException {
            int n = reader.i32();
            if (n < 0 || n > limits.collectionLength())
                throw new ProtocolException("NBT collection exceeds configured limit: "+n+" x "+elementBytes);
            if ((long) n * elementBytes > Integer.MAX_VALUE) throw new ProtocolException("NBT collection byte count overflows");
            checkBytes(n * elementBytes);
            return n;
        }
        private String utf() throws IOException {
            int n = reader.u16();
            checkBytes(n);
            if (utfScratch != null) return utfScratch.read(reader, n);
            byte[] wire = new byte[n + 2];
            wire[0] = (byte) (n >>> 8);
            wire[1] = (byte) n;
            System.arraycopy(reader.bytes(n), 0, wire, 2, n);
            try (var in = new DataInputStream(new ByteArrayInputStream(wire))) {
                return in.readUTF();
            }
        }
    }

    public static Tag readNetwork(byte[] payload) throws IOException {
        var reader = new PacketReader(payload);
        Tag tag = readNetwork(reader, DEFAULT_LIMITS);
        reader.finish();
        return tag;
    }

    public static Tag readNetwork(PacketReader reader, Limits limits) throws IOException {
        var budget = new ReadBudget(reader, limits, false);
        Tag result = readPayload(budget, reader.u8(), 0);
        budget.checkBytes(0);
        return result;
    }

    public static Named readNamed(byte[] payload, Limits limits) throws IOException {
        var reader = new PacketReader(payload);
        Named result = readNamedPrefix(reader,limits);
        reader.finish();
        return result;
    }

    /** Detached NbtIo-style read: bound this root without requiring EOF after it. */
    public static Named readNamedPrefix(PacketReader reader, Limits limits) throws IOException {
        var budget = new ReadBudget(reader, limits, true);
        int type = reader.u8();
        String name = type == 0 ? "" : budget.utf();
        Tag tag = readPayload(budget, type, 0);
        budget.checkBytes(0);
        return new Named(name, tag);
    }

    private static Tag readPayload(ReadBudget b, int type, int depth) throws IOException {
        b.tag(depth);
        PacketReader r = b.reader;
        return switch (type) {
            case 0 -> End.INSTANCE;
            case 1 -> new ByteTag((byte) r.u8());
            case 2 -> new ShortTag(r.i16());
            case 3 -> new IntTag(r.i32());
            case 4 -> new LongTag(r.i64());
            case 5 -> new FloatTag(r.f32());
            case 6 -> new DoubleTag(r.f64());
            case 7 -> new ByteArrayTag(r.bytes(b.count(1)));
            case 8 -> new StringTag(b.utf());
            case 9 -> {
                int element = r.u8();
                int count = b.count(0);
                if (element > 12 || (element == 0 && count != 0) || count > b.limits.tags() - b.tags) {
                    throw new ProtocolException("invalid NBT list type or count");
                }
                var list = new ArrayList<Tag>(Math.min(count, 1024));
                for (int i = 0; i < count; i++) list.add(readPayload(b, element, depth + 1));
                yield new ListTag(element, list);
            }
            case 10 -> {
                var children = new LinkedHashMap<String, Tag>();
                int next;
                int entries = 0;
                while ((next = r.u8()) != 0) {
                    if (++entries > b.limits.collectionLength()) throw new ProtocolException("too many NBT compound entries");
                    String name = b.utf();
                    children.put(name, readPayload(b, next, depth + 1));
                }
                yield new CompoundTag(b.utfScratch != null ? new ParsedCompoundMap(children) : children);
            }
            case 11 -> {
                int[] data = new int[b.count(4)];
                if (b.utfScratch != null && data.length >= 32) r.readInto(data);
                else for (int i = 0; i < data.length; i++) data[i] = r.i32();
                yield new IntArrayTag(data);
            }
            case 12 -> {
                long[] data = new long[b.count(8)];
                if (b.utfScratch != null && data.length >= 32) r.readInto(data);
                else for (int i = 0; i < data.length; i++) data[i] = r.i64();
                yield new LongArrayTag(data);
            }
            default -> throw new ProtocolException("unknown NBT type " + type);
        };
    }

    public static byte[] writeNetwork(Tag tag) throws IOException {
        return write(new Named("", tag), false);
    }

    public static byte[] writeNamed(Named named) throws IOException {
        return write(named, true);
    }

    /** Writable, thread-confined backing array for named NBT numeric payloads. */
    private static final class NamedBytes extends ByteArrayOutputStream {
        NamedBytes(int capacity) { super(capacity); }
        boolean writePacked(int[] values) {
            if (values.length < 32 || !reserve((long)values.length * Integer.BYTES)) return false;
            ByteBuffer.wrap(buf, count, values.length * Integer.BYTES).asIntBuffer().put(values);
            count += values.length * Integer.BYTES;
            return true;
        }

        boolean writePacked(long[] values) {
            if (values.length < 32 || !reserve((long)values.length * Long.BYTES)) return false;
            ByteBuffer.wrap(buf, count, values.length * Long.BYTES).asLongBuffer().put(values);
            count += values.length * Long.BYTES;
            return true;
        }

        private boolean reserve(long extra) {
            long end = count + extra;
            // Exceptional enormous values use the ordinary stream growth path.
            if (end > Integer.MAX_VALUE - 8) return false;
            if (end > buf.length) {
                int grown = Math.max((int)end, (int)Math.min(Integer.MAX_VALUE - 8L, 2L * buf.length));
                buf = Arrays.copyOf(buf, grown);
            }
            return true;
        }
    }

    /**
     * Encode a disk document and verify the default reader bounds without building a second
     * tree. Only this encoder's own output is used: its names have already been encoded by
     * writeUTF, so validation can skip their byte ranges instead of decoding them again.
     */
    public static byte[] writeNamedChecked(Named named) throws IOException {
        byte[] bytes = writeNamed(named);
        var reader = new PacketReader(bytes);
        var budget = new ReadBudget(reader, DEFAULT_LIMITS, false);
        int type = reader.u8();
        if (type != 0) skipWrittenUtf(budget);
        checkWrittenPayload(budget, type, 0);
        budget.checkBytes(0);
        reader.finish();
        return bytes;
    }

    private static void skipWrittenUtf(ReadBudget b) throws ProtocolException {
        int length = b.reader.u16();
        b.checkBytes(length);
        b.reader.skip(length);
    }

    private static void checkWrittenPayload(ReadBudget b, int type, int depth) throws ProtocolException {
        b.tag(depth);
        PacketReader r = b.reader;
        switch (type) {
            case 0 -> {}
            case 1 -> r.skip(1);
            case 2 -> r.skip(2);
            case 3, 5 -> r.skip(4);
            case 4, 6 -> r.skip(8);
            case 7 -> r.skip(b.count(1));
            case 8 -> skipWrittenUtf(b);
            case 9 -> {
                int element = r.u8();
                int count = b.count(0);
                if (element > 12 || (element == 0 && count != 0) || count > b.limits.tags() - b.tags)
                    throw new ProtocolException("invalid NBT list type or count");
                for (int i = 0; i < count; i++) checkWrittenPayload(b, element, depth + 1);
            }
            case 10 -> {
                int next, entries = 0;
                while ((next = r.u8()) != 0) {
                    if (++entries > b.limits.collectionLength()) throw new ProtocolException("too many NBT compound entries");
                    skipWrittenUtf(b);
                    checkWrittenPayload(b, next, depth + 1);
                }
            }
            case 11 -> r.skip(b.count(4) * 4);
            case 12 -> r.skip(b.count(8) * 8);
            default -> throw new ProtocolException("unknown NBT type " + type);
        }
    }

    /** A bounded capacity hint from an already encoded, closely related disk root. */
    public static byte[] writeNamed(Named named, int estimatedBytes) throws IOException {
        // Never reserve large memory merely from an estimate. Leave room for
        // small ordinary edits before normal ByteArrayOutputStream growth.
        int capacity = estimatedBytes <= 0 ? 32 : (int)Math.min(64L << 10,
                (long)estimatedBytes + Math.max(128, Math.min(4096, estimatedBytes >>> 5)));
        return write(named,true,capacity);
    }

    private static byte[] write(Named named, boolean name) throws IOException {
        return write(named,name,32);
    }

    private static byte[] write(Named named, boolean name, int capacity) throws IOException {
        var namedBytes = name ? new NamedBytes(capacity) : null;
        var bytes = name ? namedBytes : new ByteArrayOutputStream();
        try (var w = new DataOutputStream(bytes)) {
            w.writeByte(named.tag().type());
            if (name && named.tag().type() != 0) w.writeUTF(named.name());
            writePayload(named.tag(), w, 0, namedBytes);
        }
        return bytes.toByteArray();
    }

    private static void writePayload(Tag tag, DataOutputStream w, int depth, NamedBytes namedBytes) throws IOException {
        if (depth > DEFAULT_LIMITS.depth()) throw new ProtocolException("NBT depth budget exceeded");
        switch (tag) {
            case End ignored -> {}
            case ByteTag e -> w.writeByte(e.value());
            case ShortTag e -> w.writeShort(e.value());
            case IntTag e -> w.writeInt(e.value());
            case LongTag e -> w.writeLong(e.value());
            case FloatTag e -> w.writeInt(Float.floatToRawIntBits(e.value()));
            case DoubleTag e -> w.writeLong(Double.doubleToRawLongBits(e.value()));
            case ByteArrayTag e -> {
                w.writeInt(e.value.length);
                w.write(e.value);
            }
            case StringTag e -> w.writeUTF(e.value());
            case ListTag e -> {
                w.writeByte(e.elementType());
                w.writeInt(e.elements().size());
                for (Tag child : e.elements()) writePayload(child, w, depth + 1, namedBytes);
            }
            case CompoundTag e -> {
                for (var child : e.children().entrySet()) {
                    w.writeByte(child.getValue().type());
                    w.writeUTF(child.getKey());
                    writePayload(child.getValue(), w, depth + 1, namedBytes);
                }
                w.writeByte(0);
            }
            case IntArrayTag e -> {
                w.writeInt(e.value.length);
                if (namedBytes == null || !namedBytes.writePacked(e.value))
                    for (int value : e.value) w.writeInt(value);
            }
            case LongArrayTag e -> {
                w.writeInt(e.value.length);
                if (namedBytes == null || !namedBytes.writePacked(e.value))
                    for (long value : e.value) w.writeLong(value);
            }
        }
    }
}
