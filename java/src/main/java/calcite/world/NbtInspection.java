package calcite.world;

// Detached comparison profile of pinned Calcite nbt.tag and the NBT rig (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UTFDataFormatException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Standalone inspection profile. Never used to read a live packet or world file. */
final class NbtInspection {
    static final int DEPTH = 512, NODES = 65_536, BYTES = 8 << 20;
    private static final Pattern PLAIN = Pattern.compile("[A-Za-z._][A-Za-z0-9._+-]*");

    private NbtInspection() {}

    static final class Error extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        private final String kind;
        Error(String kind, String detail) { super(detail); this.kind = kind; }
        Map<String,Object> description() { return Map.of("exception",kind,"error",getMessage()); }
    }

    static Tag read(byte[] blob) {
        if (blob.length > BYTES) throw budget();
        var source = new DataInputStream(new ByteArrayInputStream(blob));
        final int type;
        try { type = source.readUnsignedByte(); }
        catch (EOFException empty) { throw new Error("EOFException", ""); }
        catch (IOException invalid) { throw reported(); }
        try { return new Reader(source).payload(type,0); }
        catch (IOException invalid) { throw reported(); }
    }

    private static Error reported() { return new Error("ReportedNbtException", "Loading NBT data"); }
    private static Error budget() { return new Error("NbtAccounterException", "NBT inspection byte or node budget exceeded"); }
    static String tooDeep() { return "Tried to read NBT tag with too high complexity, depth > 512"; }

    private static final class Reader {
        private final DataInputStream in;
        private int nodes;
        Reader(DataInputStream in) { this.in = in; }

        Tag payload(int type, int depth) throws IOException {
            if (++nodes > NODES) throw budget();
            if ((type == 9 || type == 10) && depth >= DEPTH)
                throw new Error("NbtAccounterException", tooDeep());
            return switch (type) {
                case 0 -> End.INSTANCE;
                case 1 -> new ByteTag(in.readByte());
                case 2 -> new ShortTag(in.readShort());
                case 3 -> new IntTag(in.readInt());
                case 4 -> new LongTag(in.readLong());
                case 5 -> new FloatTag(in.readFloat() + 0.0f);
                case 6 -> new DoubleTag(in.readDouble() + 0.0);
                case 7 -> {
                    int n = count(1,"ByteArrayTag");
                    byte[] data = in.readNBytes(n);
                    if (data.length != n) throw new EOFException();
                    yield new ByteArrayTag(data);
                }
                case 8 -> new StringTag(in.readUTF());
                case 9 -> {
                    int kind = in.readUnsignedByte(), n = count(1,"ListTag");
                    if (n != 0 && kind == 0) throw new Error("NbtFormatException", "Missing type on ListTag");
                    if (n > NODES - nodes) throw budget();
                    var list = new ArrayList<Tag>(Math.min(n,1024));
                    for (int i = 0; i < n; i++) {
                        Tag tag = payload(kind,depth+1);
                        if (tag instanceof CompoundTag c && c.children().size() == 1 && c.children().containsKey(""))
                            tag = c.children().get("");
                        list.add(tag);
                    }
                    yield ChunkSidecarNbt.mixedList(list);
                }
                case 10 -> {
                    var map = new HashMap<String,Tag>();
                    for (int kind; (kind = in.readUnsignedByte()) != 0;) map.put(in.readUTF(),payload(kind,depth+1));
                    yield new CompoundTag(map);
                }
                case 11 -> {
                    int[] data = new int[count(4,"IntArrayTag")];
                    for (int i = 0; i < data.length; i++) data[i] = in.readInt();
                    yield new IntArrayTag(data);
                }
                case 12 -> {
                    long[] data = new long[count(8,"LongArrayTag")];
                    for (int i = 0; i < data.length; i++) data[i] = in.readLong();
                    yield new LongArrayTag(data);
                }
                default -> throw reported();
            };
        }

        private int count(int elementBytes, String kind) throws IOException {
            int count = in.readInt();
            if (count < 0) throw new Error("NbtFormatException", kind + " length cannot be negative: " + count);
            // No allocate from a hostile declared length on its own. The already-buffered input
            // bounds length; each non-End list element needs at least one byte.
            if (!kind.equals("ListTag") && (long)count * elementBytes > in.available()) throw new EOFException();
            return count;
        }
    }

    static byte[] write(Tag tag, boolean file) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var bounded = new OutputStream() {
            private void capacity(int more) {
                if (more > BYTES - bytes.size()) throw budget();
            }
            @Override public void write(int value) { capacity(1); bytes.write(value); }
            @Override public void write(byte[] values,int offset,int length) {
                capacity(length); bytes.write(values,offset,length);
            }
        };
        try (var output = new DataOutputStream(bounded)) {
            output.writeByte(tag.type());
            if (file && tag.type() != 0) output.writeShort(0);
            payload(output,tag,file);
        }
        return bytes.toByteArray();
    }

    private static void payload(DataOutputStream out, Tag tag, boolean file) throws IOException {
        switch (tag) {
            case End ignored -> {}
            case ByteTag value -> out.writeByte(value.value());
            case ShortTag value -> out.writeShort(value.value());
            case IntTag value -> out.writeInt(value.value());
            case LongTag value -> out.writeLong(value.value());
            case FloatTag value -> out.writeFloat(value.value() + 0.0f);
            case DoubleTag value -> out.writeDouble(value.value() + 0.0);
            case StringTag value -> utf(out,value.value(),file);
            case ByteArrayTag bytes -> {
                byte[] content = bytes.value();
                out.writeInt(content.length);out.write(content);
            }
            case IntArrayTag ints -> {
                int[] content = ints.value();
                out.writeInt(content.length);
                for (int value : content) out.writeInt(value);
            }
            case LongArrayTag longs -> {
                long[] content = longs.value();
                out.writeInt(content.length);
                for (long value : content) out.writeLong(value);
            }
            case ListTag list -> {
                out.writeByte(list.elementType());out.writeInt(list.elements().size());
                for (Tag value : list.elements()) payload(out,value,file);
            }
            case CompoundTag map -> {
                for (var entry : map.children().entrySet()) {
                    out.writeByte(entry.getValue().type());
                    utf(out,entry.getKey(),file);
                    payload(out,entry.getValue(),file);
                }
                out.writeByte(0);
            }
        }
    }

    private static void utf(DataOutputStream out, String value, boolean file) throws IOException {
        try { out.writeUTF(value); }
        catch (UTFDataFormatException longString) {
            if (!file) throw longString;
            out.writeShort(0);
        }
    }

    static String print(Tag tag) {
        var out = new StringBuilder();
        print(tag,out);
        return out.toString();
    }

    private static void print(Tag tag, StringBuilder out) {
        print(tag,out,null,null);
    }

    /** Only an inspection result can show an End member; it never enters a CompoundTag. */
    static String printLogicalEndMember(CompoundTag root,String compound,String member) {
        if (!(root.children().get(compound) instanceof CompoundTag nested) || nested.children().containsKey(member))
            throw new IllegalArgumentException("cannot render logical End member");
        var out = new StringBuilder();
        print(root,out,compound,member);
        return out.toString();
    }

    private static void print(Tag tag,StringBuilder out,String compound,String member) {
        switch (tag) {
            case End ignored -> out.append("END");
            case ByteTag b -> out.append(b.value()).append('b');
            case ShortTag s -> out.append(s.value()).append('s');
            case IntTag i -> out.append(i.value());
            case LongTag l -> out.append(l.value()).append('L');
            case FloatTag f -> out.append(f.value() + 0.0f).append('f');
            case DoubleTag d -> out.append(d.value() + 0.0).append('d');
            case StringTag text -> quote(out,text.value());
            case ListTag list -> {
                out.append('[');
                for (int i = 0; i < list.elements().size(); i++) {
                    if (i > 0) out.append(',');
                    print(ChunkSidecarNbt.item(list,i),out);
                }
                out.append(']');
            }
            case CompoundTag map -> {
                out.append('{');
                boolean comma = false;
                var ordered = new TreeMap<>(map.children());
                if (member != null && compound == null) ordered.put(member,End.INSTANCE);
                for (var entry : ordered.entrySet()) {
                    if (comma) out.append(',');
                    comma = true;
                    String key = entry.getKey();
                    if (PLAIN.matcher(key).matches() && !key.equalsIgnoreCase("true") && !key.equalsIgnoreCase("false"))
                        out.append(key);
                    else quote(out,key);
                    out.append(':');
                    if (key.equals(compound)) print(entry.getValue(),out,null,member);
                    else print(entry.getValue(),out);
                }
                out.append('}');
            }
            case ByteArrayTag a -> {
                out.append("[B;");
                byte[] values = a.value();
                for (int i = 0; i < values.length; i++) {
                    if (i > 0) out.append(',');
                    out.append(values[i]).append('B');
                }
                out.append(']');
            }
            case IntArrayTag a -> {
                out.append("[I;");
                int[] values = a.value();
                for (int i = 0; i < values.length; i++) {
                    if (i > 0) out.append(',');
                    out.append(values[i]);
                }
                out.append(']');
            }
            case LongArrayTag a -> {
                out.append("[L;");
                long[] values = a.value();
                for (int i = 0; i < values.length; i++) {
                    if (i > 0) out.append(',');
                    out.append(values[i]).append('L');
                }
                out.append(']');
            }
        }
    }

    private static void quote(StringBuilder out,String text) {
        char mark = '"';
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '"' || text.charAt(i) == '\'') {
                if (text.charAt(i) == '"') mark = '\'';
                break;
            }
        }
        out.append(mark);
        String hex = "0123456789ABCDEF";
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\f' -> out.append("\\f");
                case '\b' -> out.append("\\b");
                default -> {
                    if (c < 32) out.append("\\x").append(hex.charAt(c >>> 4)).append(hex.charAt(c & 15));
                    else {
                        if (c == '\\' || c == mark) out.append('\\');
                        out.append(c);
                    }
                }
            }
        }
        out.append(mark);
    }
}
