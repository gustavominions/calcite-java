package calcite.oracle;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Detached text v1 subset: literals, object labels and ordinary presentation fields. */
final class TextLiteralOracle {
    record Result(Map<String, Object> output, List<byte[]> blobs) {}

    private static final int MAX_DEPTH = 16;
    private static final List<String> WIRE_FIELDS = List.of("text", "atlas", "sprite", "player", "hat", "fallback",
            "extra", "color", "bold", "italic", "underlined", "strikethrough", "obfuscated", "insertion", "font");
    private static final Set<String> KEYS = Set.of("type", "object", "text", "atlas", "sprite", "player", "hat",
            "fallback", "extra", "color", "bold", "italic", "underlined", "strikethrough", "obfuscated", "insertion", "font");
    private static final Set<String> PROFILE_KEYS = Set.of("name", "id");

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

        boolean object = check(tag, 0);
        var saved = BlockSavedText.read(tag);
        if (saved.error() != null) {
            if (object) throw outside();
            return new Result(Map.of("error", saved.error()), List.of());
        }
        StringBuilder plain = new StringBuilder();
        appendPlain(saved.tag(), plain);
        return new Result(Map.of("json", Json.stringifyStableComponent(toJson(saved.tag())), "plain", plain.toString()),
                List.of(NbtCodec.writeNetwork(networkOrder(saved.tag()))));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the detached literal and object text slice");
    }

    private static Tag fromJson(Object value, int depth) {
        if (depth > MAX_DEPTH) throw outside();
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte) (b ? 1 : 0));
        if (value instanceof List<?> list)
            return BlockSavedText.list(list.stream().map(item -> fromJson(item, depth + 1)).toList());
        if (value instanceof Map<?, ?> map && KEYS.containsAll(map.keySet())) {
            var fields = new HashMap<String, Tag>();
            map.forEach((key, item) -> fields.put((String) key,
                    key.equals("player") ? profileFromJson(item) : fromJson(item, depth + 1)));
            return new CompoundTag(fields);
        }
        throw outside();
    }

    private static Tag profileFromJson(Object value) {
        if (value instanceof String name) return new StringTag(name);
        if (!(value instanceof Map<?, ?> map) || !PROFILE_KEYS.containsAll(map.keySet())) throw outside();
        var profile = new HashMap<String, Tag>();
        if (map.containsKey("name")) {
            if (!(map.get("name") instanceof String name)) throw outside();
            profile.put("name", new StringTag(name));
        }
        if (map.containsKey("id")) {
            if (!(map.get("id") instanceof List<?> parts) || parts.size() != 4) throw outside();
            int[] id = new int[4];
            for (int i = 0; i < id.length; i++) {
                if (!(parts.get(i) instanceof Long part) || part < Integer.MIN_VALUE || part > Integer.MAX_VALUE)
                    throw outside();
                id[i] = part.intValue();
            }
            profile.put("id", new IntArrayTag(id));
        }
        return new CompoundTag(profile);
    }

    private static boolean check(Tag tag, int depth) {
        if (depth > MAX_DEPTH) throw outside();
        if (tag instanceof StringTag text) {
            if (!scalarString(text)) throw outside();
            return false;
        }
        if (tag instanceof ListTag list && !list.elements().isEmpty()) {
            boolean object = false;
            for (Tag child : list.elements()) object |= check(BlockSavedText.unwrap(child), depth + 1);
            return object;
        }
        if (!(tag instanceof CompoundTag component)) throw outside();
        var fields = component.children();
        boolean sprite = fields.containsKey("sprite");
        boolean player = fields.containsKey("player");
        boolean literal = fields.containsKey("text");
        if (!KEYS.containsAll(fields.keySet()) || (sprite ? 1 : 0) + (player ? 1 : 0) + (literal ? 1 : 0) != 1)
            throw outside();
        boolean object = sprite || player;
        for (var entry : fields.entrySet()) {
            Tag value = entry.getValue();
            switch (entry.getKey()) {
                case "type" -> {
                    if (!(value instanceof StringTag kind) || !kind.value().equals(literal ? "text" : "object")) throw outside();
                }
                case "object" -> {
                    if (literal || !(value instanceof StringTag kind) || !kind.value().equals(sprite ? "atlas" : "player")) throw outside();
                }
                case "text", "sprite", "color", "font", "insertion" -> { if (!scalarString(value)) throw outside(); }
                case "atlas" -> { if (!sprite || !scalarString(value)) throw outside(); }
                case "player" -> checkProfile(value);
                case "hat" -> { if (!player || !flag(value)) throw outside(); }
                case "fallback" -> {
                    if (literal) throw outside();
                    check(value, depth + 1);
                }
                case "extra" -> {
                    if (!(value instanceof ListTag list)) throw outside();
                    for (Tag child : list.elements()) object |= check(BlockSavedText.unwrap(child), depth + 1);
                }
                default -> { if (!flag(value)) throw outside(); }
            }
        }
        return object;
    }

    private static void checkProfile(Tag tag) {
        if (scalarString(tag)) return;
        if (!(tag instanceof CompoundTag profile)) throw outside();
        var fields = profile.children();
        if (fields.isEmpty() || !PROFILE_KEYS.containsAll(fields.keySet())) throw outside();
        if (fields.containsKey("name") && !scalarString(fields.get("name"))) throw outside();
        if (fields.containsKey("id") && (!(fields.get("id") instanceof IntArrayTag id) || id.value().length != 4))
            throw outside();
    }

    private static boolean flag(Tag value) {
        return value instanceof ByteTag tag && (tag.value() == 0 || tag.value() == 1);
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
            if (fields.containsKey(key)) ordered.put(key, key.equals("player") ? fields.get(key) : networkOrder(fields.get(key)));
        }
        return new CompoundTag(ordered);
    }

    private static Object toJson(Tag tag) {
        if (tag instanceof StringTag text) return text.value();
        if (tag instanceof ByteTag flag) return flag.value() != 0;
        if (tag instanceof IntArrayTag id) return Arrays.stream(id.value()).boxed().toList();
        if (tag instanceof ListTag list) return list.elements().stream().map(BlockSavedText::unwrap).map(TextLiteralOracle::toJson).toList();
        var sorted = new TreeMap<String, Object>();
        ((CompoundTag) tag).children().forEach((key, child) -> sorted.put(key, toJson(child)));
        return sorted;
    }

    private static void appendPlain(Tag tag, StringBuilder out) {
        if (tag instanceof StringTag text) out.append(text.value());
        else {
            var fields = ((CompoundTag) tag).children();
            if (fields.get("text") instanceof StringTag literal) out.append(literal.value());
            else if (fields.containsKey("fallback")) appendPlain(fields.get("fallback"), out);
            else if (fields.get("sprite") instanceof StringTag sprite) {
                out.append('[').append(shortName(sprite.value()));
                if (fields.get("atlas") instanceof StringTag atlas) out.append('@').append(shortName(atlas.value()));
                out.append(']');
            } else {
                var profile = (CompoundTag) fields.get("player");
                if (profile.children().get("name") instanceof StringTag name) out.append('[').append(name.value()).append(" head]");
                else out.append("[unknown player head]");
            }
            if (fields.get("extra") instanceof ListTag extra)
                for (Tag child : extra.elements()) appendPlain(BlockSavedText.unwrap(child), out);
        }
    }

    private static String shortName(String name) {
        return name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
    }
}
