package calcite.plugin;

import calcite.wire.NbtCodec;
import static calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The ABI's styled text markup and plain component projection. */
final class CalciteV1Text {
    private CalciteV1Text() {}
    private static final Set<String> COLORS = Set.of("black", "dark_blue", "dark_green", "dark_aqua", "dark_red",
            "dark_purple", "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white");
    private record Open(String name, Map<String, Tag> before) {}

    static byte[] parse(String input) {
        var parts = new ArrayList<Tag>();
        var stack = new ArrayList<Open>();
        Map<String, Tag> style = new HashMap<>();
        var run = new StringBuilder();
        for (int i = 0; i < input.length();) {
            char c = input.charAt(i);
            if (c == '\\' && i + 1 < input.length() && input.charAt(i + 1) == '<') {
                run.append('<'); i += 2; continue;
            }
            if (c == '<') {
                int end = input.indexOf('>', i + 1), nested = input.indexOf('<', i + 1);
                if (end >= 0 && (nested < 0 || end < nested)) {
                    String raw = input.substring(i + 1, end);
                    boolean closing = raw.startsWith("/");
                    String name = canonical((closing ? raw.substring(1) : raw).trim().toLowerCase(Locale.ROOT));
                    Map<String, Tag> next = null;
                    int found = -1;
                    if (closing) {
                        for (int k = stack.size() - 1; k >= 0; k--) if (stack.get(k).name().equals(name)) { found = k; break; }
                        if (found >= 0) next = stack.get(found).before();
                    } else if (name.equals("reset")) next = new HashMap<>();
                    else {
                        String field = switch (name) {
                            case "bold", "italic", "underlined", "strikethrough", "obfuscated" -> name;
                            default -> COLORS.contains(name) || name.matches("#[0-9a-f]{6}") ? "color" : null;
                        };
                        if (field != null) {
                            next = new HashMap<>(style);
                            next.put(field, field.equals("color") ? new StringTag(name.startsWith("#")
                                    ? name.toUpperCase(Locale.ROOT) : name) : new ByteTag((byte) 1));
                        }
                    }
                    if (next != null) {
                        flush(parts, run, style);
                        if (closing) stack.subList(found, stack.size()).clear();
                        else if (name.equals("reset")) stack.clear();
                        else stack.add(new Open(name, new HashMap<>(style)));
                        style = new HashMap<>(next); i = end + 1; continue;
                    }
                }
            }
            run.append(c); i++;
        }
        flush(parts, run, style);
        Tag root;
        if (parts.size() == 1) root = parts.getFirst();
        else if (parts.isEmpty()) root = new StringTag("");
        else {
            var fields = new HashMap<String, Tag>();
            fields.put("text", new StringTag(""));
            // NBT writes mixed lists as compounds wrapped under the empty key.
            var elements = new ArrayList<Tag>();
            boolean mixed = parts.stream().anyMatch(t -> t.type() != parts.getFirst().type());
            for (var part : parts) elements.add(mixed && part.type() != 10 ? new CompoundTag(Map.of("", part)) : part);
            fields.put("extra", new ListTag(mixed ? 10 : parts.getFirst().type(), elements));
            root = new CompoundTag(fields);
        }
        try { return NbtCodec.writeNetwork(root); }
        catch (IOException tooLong) {
            int end = Math.min(input.length(), 32767);
            while (end > 0 && Character.isHighSurrogate(input.charAt(end - 1))) end--;
            try { return NbtCodec.writeNetwork(new StringTag(input.substring(0, end))); }
            catch (IOException impossible) { return new byte[0]; }
        }
    }

    private static String canonical(String name) {
        return switch (name) {
            case "b" -> "bold"; case "i" -> "italic"; case "u" -> "underlined";
            case "st" -> "strikethrough"; case "obf" -> "obfuscated"; default -> name;
        };
    }
    private static void flush(List<Tag> parts, StringBuilder run, Map<String, Tag> style) {
        if (run.isEmpty()) return;
        var text = new StringTag(run.toString());
        if (style.isEmpty()) parts.add(text);
        else {
            var fields = new HashMap<String, Tag>();
            fields.put("text", text); fields.putAll(style); parts.add(new CompoundTag(fields));
        }
        run.setLength(0);
    }

    static String plain(byte[] input) throws IOException {
        var out = new StringBuilder();
        append(NbtCodec.readNetwork(input), out, 0);
        return out.toString();
    }
    private static void append(Tag tag, StringBuilder out, int depth) throws IOException {
        if (depth > 64) throw new IOException("component depth");
        if (tag instanceof StringTag s) { out.append(s.value()); return; }
        if (tag instanceof ListTag list) {
            if (list.elements().isEmpty()) throw new IOException("empty component list");
            for (var item : list.elements()) append(unwrap(item), out, depth + 1);
            return;
        }
        if (!(tag instanceof CompoundTag compound)) throw new IOException("not a component");
        var fields = compound.children();
        if (fields.size() == 1 && fields.containsKey("")) { append(fields.get(""), out, depth + 1); return; }
        if (fields.get("text") instanceof StringTag text) out.append(text.value());
        else if (fields.get("translate") instanceof StringTag key) {
            out.append(key.value());
            if (fields.get("with") instanceof ListTag with) for (var arg : with.elements()) {
                var value = unwrap(arg);
                if (value instanceof StringTag || value instanceof CompoundTag || value instanceof ListTag) {
                    out.append(' '); append(value, out, depth + 1);
                }
            }
        } else if (!(fields.containsKey("keybind") || fields.containsKey("score") || fields.containsKey("selector")
                || fields.containsKey("nbt") || fields.containsKey("sprite") || fields.containsKey("player")))
            throw new IOException("missing component contents");
        if (fields.containsKey("extra")) {
            if (!(fields.get("extra") instanceof ListTag extra) || extra.elements().isEmpty()) throw new IOException("invalid siblings");
            for (var item : extra.elements()) append(unwrap(item), out, depth + 1);
        }
    }
    private static Tag unwrap(Tag tag) {
        return tag instanceof CompoundTag c && c.children().size() == 1 && c.children().containsKey("")
                ? c.children().get("") : tag;
    }
}
