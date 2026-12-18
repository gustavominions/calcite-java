package calcite.oracle;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Detached text v1 subset: literal components and their ordinary presentation fields. */
final class TextLiteralOracle {
    record Result(Map<String, Object> output, List<byte[]> blobs) {}

    private static final int MAX_DEPTH = 16;
    private static final List<String> WIRE_FIELDS = List.of("text", "extra", "color", "bold", "italic", "underlined",
            "strikethrough", "obfuscated", "insertion", "font");
    private static final Set<String> KEYS = Set.of("type", "text", "extra", "color", "bold", "italic", "underlined",
            "strikethrough", "obfuscated", "insertion", "font");

    private TextLiteralOracle() {}

    static Result run(Map<String, Object> input, List<byte[]> blobs) throws IOException {
        if (!blobs.isEmpty()) throw new IllegalArgumentException("text takes no blobs");
        if (input.size() != 1) throw outside();
        Tag tag;
        if (input.get("json") instanceof String json && json.length() <= 16_384) {
            try { tag = fromJson(Json.parse(json), 0); }
            catch (IllegalArgumentException syntax) { throw outside(); }
        } else if (input.get("snbt") instanceof String snbt && snbt.length() <= 16_384) {
            var read = CommandSnbtPrefix.read(snbt, 0).orElseThrow(TextLiteralOracle::outside);
            if (read.value() == null || !snbt.substring(read.end()).chars().allMatch(c -> " \t\r\n".indexOf(c) >= 0))
                throw outside();
            tag = read.value();
        } else throw outside();

        check(tag, 0);
        var saved = BlockSavedText.read(tag);
        if (saved.error() != null) return new Result(Map.of("error", saved.error()), List.of());
        StringBuilder plain = new StringBuilder();
        appendPlain(saved.tag(), plain);
        return new Result(Map.of("json", Json.stringifyStableComponent(toJson(saved.tag())), "plain", plain.toString()),
                List.of(NbtCodec.writeNetwork(networkOrder(saved.tag()))));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the detached literal text slice");
    }

    private static Tag fromJson(Object value, int depth) {
        if (depth > MAX_DEPTH) throw outside();
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte) (b ? 1 : 0));
        if (value instanceof List<?> list)
            return BlockSavedText.list(list.stream().map(item -> fromJson(item, depth + 1)).toList());
        if (value instanceof Map<?, ?> map && KEYS.containsAll(map.keySet())) {
            var fields = new HashMap<String, Tag>();
            map.forEach((key, item) -> fields.put((String) key, fromJson(item, depth + 1)));
            return new CompoundTag(fields);
        }
        throw outside();
    }

    private static void check(Tag tag, int depth) {
        if (depth > MAX_DEPTH) throw outside();
        if (tag instanceof StringTag text) {
            if (!scalarString(text)) throw outside();
        } else if (tag instanceof ListTag list && !list.elements().isEmpty()) {
            for (Tag child : list.elements()) check(BlockSavedText.unwrap(child), depth + 1);
        } else if (tag instanceof CompoundTag component) {
            var fields = component.children();
            if (!KEYS.containsAll(fields.keySet()) || !scalarString(fields.get("text"))) throw outside();
            fields.forEach((key, value) -> {
                switch (key) {
                    case "type" -> { if (!(value instanceof StringTag kind) || !kind.value().equals("text")) throw outside(); }
                    case "text" -> { }
                    case "color", "font", "insertion" -> { if (!scalarString(value)) throw outside(); }
                    case "extra" -> {
                        if (!(value instanceof ListTag list)) throw outside();
                        for (Tag child : list.elements()) check(BlockSavedText.unwrap(child), depth + 1);
                    }
                    default -> { if (!(value instanceof ByteTag flag) || flag.value() < 0 || flag.value() > 1) throw outside(); }
                }
            });
        } else throw outside();
    }

    private static boolean scalarString(Tag tag) {
        return tag instanceof StringTag s && s.value().codePoints().noneMatch(c -> c >= 0xd800 && c <= 0xdfff);
    }

    private static Tag networkOrder(Tag tag) {
        if (tag instanceof ListTag list)
            return new ListTag(list.elementType(), list.elements().stream().map(TextLiteralOracle::networkOrder).toList());
        if (!(tag instanceof CompoundTag component)) return tag;
        var fields = component.children();
        if (fields.containsKey("")) return new CompoundTag(Map.of("", networkOrder(fields.get(""))));
        // the network codec inserts contents, siblings and style in this order into a default hashmap
        var ordered = new HashMap<String, Tag>(16);
        for (String key : WIRE_FIELDS) {
            if (fields.containsKey(key)) ordered.put(key, networkOrder(fields.get(key)));
        }
        return new CompoundTag(ordered);
    }

    private static Object toJson(Tag tag) {
        if (tag instanceof StringTag text) return text.value();
        if (tag instanceof ByteTag flag) return flag.value() != 0;
        if (tag instanceof ListTag list) return list.elements().stream().map(BlockSavedText::unwrap).map(TextLiteralOracle::toJson).toList();
        var sorted = new TreeMap<String, Object>();
        ((CompoundTag) tag).children().forEach((key, child) -> sorted.put(key, toJson(child)));
        return sorted;
    }

    private static void appendPlain(Tag tag, StringBuilder out) {
        if (tag instanceof StringTag text) out.append(text.value());
        else {
            var fields = ((CompoundTag) tag).children();
            out.append(((StringTag) fields.get("text")).value());
            if (fields.get("extra") instanceof ListTag extra)
                for (Tag child : extra.elements()) appendPlain(BlockSavedText.unwrap(child), out);
        }
    }
}
