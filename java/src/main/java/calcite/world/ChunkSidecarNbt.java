package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Typed, bounded NBT helpers shared by detached entity and POI region records. */
final class ChunkSidecarNbt {
    private static final List<String> NAMES = List.of(
            "END", "BYTE", "SHORT", "INT", "LONG", "FLOAT", "DOUBLE", "BYTE[]", "STRING", "LIST",
            "COMPOUND", "INT[]", "LONG[]");

    private ChunkSidecarNbt() {}

    static CompoundTag snbt(String source) { return (CompoundTag) convert(SnbtText.compound(source)); }

    private static Tag convert(SnbtText.Value value) {
        return switch (value) {
            case SnbtText.Text text -> new StringTag(text.value());
            case SnbtText.Number n -> switch (n.kind()) {
                case 'b' -> new ByteTag(n.value().byteValue());
                case 's' -> new ShortTag(n.value().shortValue());
                case 'i' -> new IntTag(n.value().intValue());
                case 'l' -> new LongTag(n.value().longValue());
                case 'f' -> new FloatTag(n.value().floatValue() + 0.0f);
                case 'd' -> new DoubleTag(n.value().doubleValue() + 0.0);
                default -> throw new AssertionError("unknown SNBT number kind");
            };
            case SnbtText.Compound fields -> {
                var map = new HashMap<String, Tag>();
                fields.entries().forEach((key, child) -> map.put(key, convert(child)));
                yield new CompoundTag(map);
            }
            case SnbtText.Sequence sequence -> {
                var values = sequence.values();
                switch (sequence.arrayKind()) {
                    case 'b' -> {
                        byte[] array = new byte[values.size()];
                        for (int i = 0; i < array.length; i++) array[i] = ((SnbtText.Number)values.get(i)).value().byteValue();
                        yield new ByteArrayTag(array);
                    }
                    case 'i' -> {
                        int[] array = new int[values.size()];
                        for (int i = 0; i < array.length; i++) array[i] = ((SnbtText.Number)values.get(i)).value().intValue();
                        yield new IntArrayTag(array);
                    }
                    case 'l' -> {
                        long[] array = new long[values.size()];
                        for (int i = 0; i < array.length; i++) array[i] = ((SnbtText.Number)values.get(i)).value().longValue();
                        yield new LongArrayTag(array);
                    }
                    default -> {
                        var list = new ArrayList<Tag>(values.size());
                        for (var item : values) list.add(convert(item));
                        yield mixedList(list);
                    }
                }
            }
        };
    }

    /** NBT's physical LIST is uniform; vanilla encodes mixed elements as anonymous compounds. */
    static ListTag mixedList(List<Tag> values) {
        if (values.isEmpty()) return new ListTag(0, List.of());
        int kind = values.getFirst().type();
        if (values.stream().allMatch(item -> item.type() == kind)) return new ListTag(kind, values);
        var wrapped = new ArrayList<Tag>(values.size());
        for (var item : values) {
            wrapped.add(item instanceof CompoundTag c && !(c.children().size() == 1 && c.children().containsKey(""))
                    ? item : new CompoundTag(Map.of("", item)));
        }
        return new ListTag(10, wrapped);
    }

    static Tag item(ListTag list, int index) {
        Tag tag = list.elements().get(index);
        if (tag instanceof CompoundTag c && c.children().size() == 1 && c.children().containsKey(""))
            return c.children().get("");
        return tag;
    }

    static List<Tag> elements(Tag tag) {
        return switch (tag) {
            case ListTag list -> {
                var out = new ArrayList<Tag>(list.elements().size());
                for (int i = 0; i < list.elements().size(); i++) out.add(item(list, i));
                yield out;
            }
            case ByteArrayTag bytes -> {
                var out = new ArrayList<Tag>();
                for (byte b : bytes.value()) out.add(new ByteTag(b));
                yield out;
            }
            case IntArrayTag ints -> {
                var out = new ArrayList<Tag>();
                for (int i : ints.value()) out.add(new IntTag(i));
                yield out;
            }
            case LongArrayTag longs -> {
                var out = new ArrayList<Tag>();
                for (long l : longs.value()) out.add(new LongTag(l));
                yield out;
            }
            case null, default -> null;
        };
    }

    record FixedInts(int[] numbers, String error) {}

    static FixedInts fixedInts(Tag tag, int count) {
        var elements = elements(tag);
        if (elements == null) return new FixedInts(null, "Not a list");
        var values = new int[count];
        for (int i = 0; i < elements.size(); i++) {
            Number number = number(elements.get(i));
            if (number == null) return new FixedInts(null, "Some elements are not ints: " + render(tag, false));
            if (i < count) values[i] = number.intValue();
        }
        return new FixedInts(elements.size() < count ? null : values,
                elements.size() != count ? "Input is not a list of " + count + " ints" : null);
    }

    /** Native NumericTag.longValue: floating NBT is floored then
     * saturated, as storage/chunk.calx long_or reads chunk metadata. */
    static long longValue(Tag tag,long fallback) {
        var n=number(tag);
        if(n==null)return fallback;
        return tag instanceof FloatTag||tag instanceof DoubleTag?(long)Math.floor(n.doubleValue()):n.longValue();
    }

    static Number number(Tag tag) {
        return switch (tag) {
            case ByteTag b -> b.value();
            case ShortTag s -> s.value();
            case IntTag i -> i.value();
            case LongTag l -> l.value();
            case FloatTag f -> f.value();
            case DoubleTag d -> d.value();
            case null, default -> null;
        };
    }

    /** Numeric arrays or a list with only numbers, as the historical chunk fixes read them. */
    static long[] longStream(Tag tag) {
        if (tag instanceof LongArrayTag longs) return longs.value();
        var items = elements(tag);
        if (items == null) return new long[0];
        var out = new long[items.size()];
        for (int i = 0; i < out.length; i++) {
            Number n = number(items.get(i));
            if (n == null) return new long[0];
            out[i] = n.longValue();
        }
        return out;
    }

    static int version(CompoundTag tag, int fallback) {
        Number n = number(tag.children().get("DataVersion"));
        return n == null ? fallback : n.intValue();
    }

    static String typeName(Tag tag) { return NAMES.get(tag.type()); }

    static byte[] write(CompoundTag tag) throws IOException {
        byte[] bytes = NbtCodec.writeNamed(new Named("", tag));
        // Reject our writes if the bounded binary decoder would reject them on reopen.
        NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS);
        return bytes;
    }

    static CompoundTag read(byte[] bytes) throws IOException {
        Named value = NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS);
        if (!(value.tag() instanceof CompoundTag tag) || !value.name().isEmpty())
            throw new IOException("chunk sidecar root must be an unnamed compound");
        return tag;
    }

    static String render(Tag tag, boolean logged) {
        if (logged && tag instanceof ListTag list) {
            var out = new StringBuilder("[");
            for (int i = 0; i < list.elements().size(); i++) {
                if (i > 0) out.append(", ");
                out.append(render(item(list, i), true));
            }
            return out.append(']').toString();
        }
        return SnbtText.render(toText(tag));
    }

    private static SnbtText.Value toText(Tag tag) {
        if (tag instanceof StringTag text) return new SnbtText.Text(text.value());
        if (tag instanceof CompoundTag c) {
            var entries = new HashMap<String, SnbtText.Value>();
            c.children().forEach((name, item) -> entries.put(name, toText(item)));
            return new SnbtText.Compound(entries);
        }
        if (tag instanceof ListTag || tag instanceof ByteArrayTag || tag instanceof IntArrayTag || tag instanceof LongArrayTag) {
            char type = switch (tag) {
                case ByteArrayTag ignored -> 'b';
                case IntArrayTag ignored -> 'i';
                case LongArrayTag ignored -> 'l';
                default -> 0;
            };
            var list = new ArrayList<SnbtText.Value>();
            for (Tag item : elements(tag)) list.add(toText(item));
            return new SnbtText.Sequence(list, type);
        }
        var n = number(tag);
        if (n == null) return new SnbtText.Text("END");
        return new SnbtText.Number(n, " bsilfd".charAt(tag.type()));
    }
}
