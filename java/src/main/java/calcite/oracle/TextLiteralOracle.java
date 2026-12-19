package calcite.oracle;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Detached text v1 subset: literals, object labels, keybinds and textual translations. */
final class TextLiteralOracle {
    record Result(Map<String, Object> output, List<byte[]> blobs) {}

    private static final int MAX_DEPTH = 16, MAX_PLAIN = 65_536;
    private static final List<String> WIRE_FIELDS = List.of("text", "translate", "keybind", "atlas", "sprite", "player", "hat", "fallback", "with",
            "extra", "color", "bold", "italic", "underlined", "strikethrough", "obfuscated", "insertion", "font");
    private static final Set<String> KEYS = Set.of("type", "object", "text", "translate", "keybind", "with", "atlas", "sprite", "player", "hat",
            "fallback", "extra", "color", "bold", "italic", "underlined", "strikethrough", "obfuscated", "insertion", "font");
    private static final Set<String> PROFILE_KEYS = Set.of("name", "id");

    private TextLiteralOracle() {}

    static Result run(Map<String, Object> input, List<byte[]> blobs) throws IOException {
        return run(input, blobs, null);
    }

    static Result run(Map<String, Object> input, List<byte[]> blobs, Map<String, String> language) throws IOException {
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

        boolean object = check(tag, 0, language != null);
        var saved = BlockSavedText.read(tag);
        if (saved.error() != null) {
            if (object) throw outside();
            return new Result(Map.of("error", saved.error()), List.of());
        }
        StringBuilder plain = new StringBuilder();
        appendPlain(saved.tag(), plain, language);
        return new Result(Map.of("json", Json.stringifyStableComponent(toJson(saved.tag())), "plain", plain.toString()),
                List.of(NbtCodec.writeNetwork(networkOrder(saved.tag()))));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the detached text slice");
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

    private static boolean check(Tag tag, int depth, boolean translates) {
        if (depth > MAX_DEPTH) throw outside();
        if (tag instanceof StringTag text) {
            if (!scalarString(text)) throw outside();
            return false;
        }
        if (tag instanceof ListTag list && !list.elements().isEmpty()) {
            boolean object = false;
            for (Tag child : list.elements()) object |= check(BlockSavedText.unwrap(child), depth + 1, translates);
            return object;
        }
        if (!(tag instanceof CompoundTag component)) throw outside();
        var fields = component.children();
        boolean sprite = fields.containsKey("sprite");
        boolean player = fields.containsKey("player");
        boolean literal = fields.containsKey("text");
        boolean translation = fields.containsKey("translate");
        boolean keybind = fields.containsKey("keybind");
        if (!KEYS.containsAll(fields.keySet()) || (translation && !translates)
                || (sprite ? 1 : 0) + (player ? 1 : 0) + (literal ? 1 : 0)
                + (translation ? 1 : 0) + (keybind ? 1 : 0) != 1)
            throw outside();
        boolean object = sprite || player;
        String type = object ? "object" : literal ? "text" : translation ? "translatable" : "keybind";
        for (var entry : fields.entrySet()) {
            Tag value = entry.getValue();
            switch (entry.getKey()) {
                case "type" -> {
                    if (!(value instanceof StringTag kind) || !kind.value().equals(type)) throw outside();
                }
                case "object" -> {
                    if ((!sprite && !player) || !(value instanceof StringTag kind) || !kind.value().equals(sprite ? "atlas" : "player")) throw outside();
                }
                case "text", "translate", "keybind", "sprite", "color", "font", "insertion" -> { if (!scalarString(value)) throw outside(); }
                case "atlas" -> { if (!sprite || !scalarString(value)) throw outside(); }
                case "player" -> checkProfile(value);
                case "hat" -> { if (!player || !flag(value)) throw outside(); }
                case "fallback" -> {
                    if (translation) {
                        if (!scalarString(value)) throw outside();
                    } else {
                        if (!sprite && !player) throw outside();
                        check(value, depth + 1, translates);
                    }
                }
                case "extra", "with" -> {
                    if ((entry.getKey().equals("with") && !translation) || !(value instanceof ListTag list))
                        throw outside();
                    for (Tag child : list.elements()) object |= check(BlockSavedText.unwrap(child), depth + 1, translates);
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

    private static void appendPlain(Tag tag, StringBuilder out, Map<String, String> language) {
        if (tag instanceof StringTag text) append(out, text.value());
        else {
            var fields = ((CompoundTag) tag).children();
            if (fields.get("text") instanceof StringTag literal) append(out, literal.value());
            else if (fields.get("keybind") instanceof StringTag keybind) append(out, keybind.value());
            else if (fields.get("translate") instanceof StringTag key) {
                String fallback = fields.get("fallback") instanceof StringTag f ? f.value() : key.value();
                String format = language.getOrDefault(key.value(), fallback);
                List<Tag> args = fields.get("with") instanceof ListTag with ? with.elements() : List.of();
                appendTranslation(format, args, out, language);
            } else if (fields.containsKey("fallback")) appendPlain(fields.get("fallback"), out, language);
            else if (fields.get("sprite") instanceof StringTag sprite) {
                String atlas = fields.get("atlas") instanceof StringTag a ? "@" + shortName(a.value()) : "";
                append(out, "[" + shortName(sprite.value()) + atlas + "]");
            } else {
                var profile = (CompoundTag) fields.get("player");
                if (profile.children().get("name") instanceof StringTag name) append(out, "[" + name.value() + " head]");
                else append(out, "[unknown player head]");
            }
            if (fields.get("extra") instanceof ListTag extra)
                for (Tag child : extra.elements()) appendPlain(BlockSavedText.unwrap(child), out, language);
        }
    }

    private record Placeholder(int start, int end, int argument) {}

    private static void appendTranslation(String format, List<Tag> args, StringBuilder out,
                                          Map<String, String> language) {
        // Validate the complete template before rendering: one invalid token leaves the format intact.
        var placeholders = new ArrayList<Placeholder>();
        int next = 0;
        for (int start = format.indexOf('%'); start >= 0;) {
            int kind = start + 1;
            long position = 0;
            while (kind < format.length() && digit(format.charAt(kind))) {
                position = position * 10 + format.charAt(kind) - '0';
                if (position > Integer.MAX_VALUE) { append(out, format); return; }
                kind++;
            }
            boolean positional = kind > start + 1 && kind < format.length() && format.charAt(kind) == '$';
            kind = positional ? kind + 1 : start + 1;
            if (kind == format.length()) { append(out, format); return; }
            char letter = format.charAt(kind);
            int argument = -1;
            if (letter != '%' || positional) {
                argument = positional ? (int) position - 1 : next++;
                if (letter != 's' || argument < 0 || argument >= args.size()) { append(out, format); return; }
            }
            placeholders.add(new Placeholder(start, kind + 1, argument));
            start = format.indexOf('%', kind + 1);
        }
        int copied = 0;
        var rendered = new String[args.size()];
        for (Placeholder part : placeholders) {
            append(out, format.substring(copied, part.start));
            if (part.argument < 0) append(out, "%");
            else {
                if (rendered[part.argument] == null) {
                    var argument = new StringBuilder();
                    appendPlain(BlockSavedText.unwrap(args.get(part.argument)), argument, language);
                    rendered[part.argument] = argument.toString();
                }
                append(out, rendered[part.argument]);
            }
            copied = part.end;
        }
        append(out, format.substring(copied));
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private static void append(StringBuilder out, String part) {
        if (part.length() > MAX_PLAIN - out.length()) throw outside();
        out.append(part);
    }

    private static String shortName(String name) {
        return name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
    }
}
