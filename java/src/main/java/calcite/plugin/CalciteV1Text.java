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

    static String plain(byte[] input, Map<String,String> language) throws IOException {
        Tag component = NbtCodec.readNetwork(input);
        validate(component, 0);
        var shown = new Shown(language);
        shown.append(component, 0);
        return shown.out.toString();
    }

    // Decode the whole value even when an argument isn't used or display limits cut it short.
    private static void validate(Tag tag, int depth) throws IOException {
        if (depth > 64) throw new IOException("component depth");
        if (tag instanceof StringTag) return;
        if (tag instanceof ListTag list) {
            if (list.elements().isEmpty()) throw new IOException("empty component list");
            for (var item : list.elements()) validate(unwrap(item), depth + 1);
            return;
        }
        if (!(tag instanceof CompoundTag compound)) throw new IOException("not a component");
        var fields = compound.children();
        if (fields.size() == 1 && fields.containsKey("")) { validate(fields.get(""), depth + 1); return; }
        if (fields.get("translate") instanceof StringTag && !(fields.get("text") instanceof StringTag)) {
            if (fields.containsKey("with")) {
                if (!(fields.get("with") instanceof ListTag with)) throw new IOException("invalid translation arguments");
                for (Tag item : with.elements()) {
                    Tag arg = unwrap(item);
                    if (!(arg instanceof ByteTag || arg instanceof ShortTag || arg instanceof IntTag || arg instanceof LongTag
                            || arg instanceof FloatTag || arg instanceof DoubleTag)) validate(arg, depth + 1);
                }
            }
        } else if (!(fields.get("text") instanceof StringTag || fields.get("keybind") instanceof StringTag
                || fields.get("selector") instanceof StringTag || fields.containsKey("nbt") || fields.containsKey("score")
                || fields.containsKey("sprite") || fields.containsKey("player"))) throw new IOException("missing component contents");
        if ((fields.containsKey("sprite") || fields.containsKey("player")) && fields.containsKey("fallback"))
            validate(fields.get("fallback"), depth + 1);
        if (fields.containsKey("extra")) {
            if (!(fields.get("extra") instanceof ListTag extra) || extra.elements().isEmpty()) throw new IOException("invalid siblings");
            for (var item : extra.elements()) validate(unwrap(item), depth + 1);
        }
    }

    private record Format(String text, int args) {}
    private record Part(int start, int end, int argument) {}

    // A malformed placeholder makes the entire translation literal.
    private static List<Part> parts(Format format) {
        String s = format.text();
        var result = new ArrayList<Part>();
        int next = 0, from = 0;
        while (from < s.length()) {
            int at = s.indexOf('%', from);
            if (at < 0) { result.add(new Part(from, s.length(), -1)); break; }
            if (at > from) result.add(new Part(from, at, -1));
            int i = at + 1;
            long index = 0;
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                index = index * 10 + s.charAt(i++) - '0';
                if (index > Integer.MAX_VALUE) return List.of(new Part(0, s.length(), -1));
            }
            boolean positional = i != at + 1 && i < s.length() && s.charAt(i) == '$';
            if (positional) i++;
            else i = at + 1;
            if (i < s.length() && s.charAt(i) == '%' && i == at + 1) {
                result.add(new Part(at, at + 1, -1));
            } else {
                int arg = positional ? (int)index - 1 : next++;
                if (i >= s.length() || s.charAt(i) != 's' || arg < 0 || arg >= format.args())
                    return List.of(new Part(0, s.length(), -1));
                result.add(new Part(0, 0, arg));
            }
            from = i + 1;
        }
        return result;
    }

    private static final class Shown {
        private final Map<String,String> language;
        private final StringBuilder out = new StringBuilder();
        private final Map<Format,List<Part>> formats = new HashMap<>();
        private int pieces, visits;
        private boolean full;
        Shown(Map<String,String> language) { this.language = language; }

        void put(String text, int start, int end) {
            if (full || ++pieces > 65_536 || out.length() >= 1_048_576) { full = true; return; }
            if (end - start > 1_048_576 - out.length()) {
                end = start + 1_048_576 - out.length();
                if (end > start && Character.isHighSurrogate(text.charAt(end - 1))) end--;
                full = true;
            }
            out.append(text, start, end);
        }
        void put(String text) { put(text, 0, text.length()); }

        void append(Tag tag, int depth) throws IOException {
            if (full || ++visits > 262_144) { full = true; return; }
            if (depth > 64) throw new IOException("component depth");
            if (tag instanceof StringTag s) { if (!s.value().isEmpty()) put(s.value()); return; }
            if (tag instanceof ListTag list) {
                if (list.elements().isEmpty()) throw new IOException("empty component list");
                for (var item : list.elements()) { if (full) break; append(unwrap(item), depth + 1); }
                return;
            }
            if (!(tag instanceof CompoundTag compound)) throw new IOException("not a component");
            var fields = compound.children();
            if (fields.size() == 1 && fields.containsKey("")) { append(fields.get(""), depth + 1); return; }
            if (fields.get("text") instanceof StringTag text) { if (!text.value().isEmpty()) put(text.value()); }
            else if (fields.get("translate") instanceof StringTag key) {
                String fallback = fields.get("fallback") instanceof StringTag f ? f.value() : key.value();
                String format = language.getOrDefault(key.value(), fallback);
                List<Tag> args = fields.get("with") instanceof ListTag with ? with.elements() : List.of();
                for (var part : formats.computeIfAbsent(new Format(format, args.size()), CalciteV1Text::parts)) {
                    if (full) break;
                    if (part.argument() < 0) put(format, part.start(), part.end());
                    else argument(unwrap(args.get(part.argument())), depth + 1);
                }
            } else if (fields.get("keybind") instanceof StringTag keybind) put(keybind.value());
            else if (fields.get("selector") instanceof StringTag selector) put(selector.value());
            else if (fields.containsKey("sprite") || fields.containsKey("player")) {
                if (fields.containsKey("fallback")) append(fields.get("fallback"), depth + 1);
                else if (fields.get("sprite") instanceof StringTag sprite) {
                    String atlas = fields.get("atlas") instanceof StringTag a ? shortId(a.value()) : "blocks";
                    put("[" + shortId(sprite.value()) + (atlas.equals("blocks") ? "" : "@" + atlas) + "]");
                } else {
                    String name = fields.get("player") instanceof CompoundTag profile
                            && profile.children().get("name") instanceof StringTag n ? n.value() : null;
                    put(name == null ? "[unknown player head]" : "[" + name + " head]");
                }
            } else if (!(fields.containsKey("score") || fields.containsKey("nbt"))) throw new IOException("missing component contents");
            if (fields.containsKey("extra")) {
                if (!(fields.get("extra") instanceof ListTag extra) || extra.elements().isEmpty()) throw new IOException("invalid siblings");
                for (var item : extra.elements()) { if (full) break; append(unwrap(item), depth + 1); }
            }
        }

        void argument(Tag value, int depth) throws IOException {
            switch (value) {
                case ByteTag n -> put(Byte.toString(n.value()));
                case ShortTag n -> put(Short.toString(n.value()));
                case IntTag n -> put(Integer.toString(n.value()));
                case LongTag n -> put(Long.toString(n.value()));
                case FloatTag n -> put(Float.toString(n.value()));
                case DoubleTag n -> put(Double.toString(n.value()));
                default -> append(value, depth);
            }
        }
    }

    private static String shortId(String name) { return name.startsWith("minecraft:") ? name.substring(10) : name; }
    private static Tag unwrap(Tag tag) {
        return tag instanceof CompoundTag c && c.children().size() == 1 && c.children().containsKey("")
                ? c.children().get("") : tag;
    }
}
