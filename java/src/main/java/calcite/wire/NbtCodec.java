package calcite.wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
            var copy = new LinkedHashMap<String, Tag>();
            for (var e : children.entrySet()) {
                Tag child = Objects.requireNonNull(e.getValue());
                if (child == End.INSTANCE) throw new IllegalArgumentException("End is not a compound value");
                copy.put(Objects.requireNonNull(e.getKey()), child);
            }
            children = Collections.unmodifiableMap(copy);
        }
        public int type() { return 10; }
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
        public int length() { return value.length; }
        public long get(int index) { return value[index]; }
        public int type() { return 12; }
        @Override public boolean equals(Object o) { return o instanceof LongArrayTag a && java.util.Arrays.equals(value, a.value); }
        @Override public int hashCode() { return java.util.Arrays.hashCode(value); }
    }

    public record Named(String name, Tag tag) {
        public Named { Objects.requireNonNull(name); Objects.requireNonNull(tag); }
    }

    private static final class ReadBudget {
        private final PacketReader reader;
        private final Limits limits;
        private final int start;
        private int tags;
        private ReadBudget(PacketReader reader, Limits limits) {
            this.reader = reader;
            this.limits = limits;
            start = reader.position();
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
        var budget = new ReadBudget(reader, limits);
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
        var budget = new ReadBudget(reader, limits);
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
                yield new CompoundTag(children);
            }
            case 11 -> {
                int[] data = new int[b.count(4)];
                for (int i = 0; i < data.length; i++) data[i] = r.i32();
                yield new IntArrayTag(data);
            }
            case 12 -> {
                long[] data = new long[b.count(8)];
                for (int i = 0; i < data.length; i++) data[i] = r.i64();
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

    private static byte[] write(Named named, boolean name) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var w = new DataOutputStream(bytes)) {
            w.writeByte(named.tag().type());
            if (name && named.tag().type() != 0) w.writeUTF(named.name());
            writePayload(named.tag(), w, 0);
        }
        return bytes.toByteArray();
    }

    private static void writePayload(Tag tag, DataOutputStream w, int depth) throws IOException {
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
                for (Tag child : e.elements()) writePayload(child, w, depth + 1);
            }
            case CompoundTag e -> {
                for (var child : e.children().entrySet()) {
                    w.writeByte(child.getValue().type());
                    w.writeUTF(child.getKey());
                    writePayload(child.getValue(), w, depth + 1);
                }
                w.writeByte(0);
            }
            case IntArrayTag e -> {
                w.writeInt(e.value.length);
                for (int value : e.value) w.writeInt(value);
            }
            case LongArrayTag e -> {
                w.writeInt(e.value.length);
                for (long value : e.value) w.writeLong(value);
            }
        }
    }
}
