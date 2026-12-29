package calcite.pack;

import calcite.command.BlockSavedText;
import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static calcite.pack.PackOrder.Level.WARN;

/** An in-memory subset of pack metadata. No pack is opened and descriptions are never evaluated. */
public record PackMetadata(String descriptionJson, PackFormat.Compatibility compatibility,
                           int features, List<String> overlays) {
    private static final String FALLBACK = "Error reading pack metadata, attempting fallback type\n";
    private static final List<String> FLAGS = List.of("bold", "italic", "underlined", "strikethrough", "obfuscated");
    private static final Set<String> DESCRIPTION_KEYS = Set.of("type", "text", "translate", "keybind", "object", "atlas", "sprite", "fallback", "with", "extra",
            "color", "shadow_color", "bold", "italic", "underlined", "strikethrough", "obfuscated", "insertion", "font");

    public PackMetadata { overlays = List.copyOf(overlays); }

    public record Result(Optional<PackMetadata> metadata, List<PackOrder.Line> logs) {
        public Result { logs = List.copyOf(logs); }
    }

    /** Null input means missing metadata. An unsupported description is distinct from invalid metadata. */
    public static Result decode(String id, String input) {
        var logs = new ArrayList<PackOrder.Line>();
        if (input == null) return missing(id, logs);

        Map<?, ?> root;
        try {
            var first = JsonReader.parseFirstDocument(input);
            if (first.isEmpty()) throw new IllegalArgumentException(endOfInput(input));
            Object value = first.get().value();
            if (!(value instanceof Map<?, ?> object)) {
                String type = value == null ? "JsonNull" : value instanceof List<?> ? "JsonArray" : "JsonPrimitive";
                throw new IllegalArgumentException("com.google.gson.JsonSyntaxException: Expected a "
                        + "com.google.gson.JsonObject but was com.google.gson." + type + "; at path $");
            }
            root = object;
        } catch (IllegalArgumentException ex) {
            String line = ex.getMessage().startsWith("com.google.gson.") ? ex.getMessage()
                    : "com.google.gson.JsonParseException: com.google.gson.stream.MalformedJsonException:"
                    + " pack.mcmeta isn't JSON as strict Gson reads it";
            logs.add(new PackOrder.Line(WARN, FALLBACK + line));
            logs.add(new PackOrder.Line(WARN, "Failed to read pack " + id + " metadata\n" + line));
            return empty(logs);
        }
        if (!root.containsKey("pack")) return missing(id, logs);

        String description;
        try {
            var pack = object(root.get("pack"));
            description = description(needed(pack, "description"));
        } catch (IllegalArgumentException ex) {
            logs.add(new PackOrder.Line(WARN, FALLBACK + exceptionLine(ex)));
            return failed(id, ex, logs);
        }

        var pack = (Map<?, ?>)root.get("pack");
        PackFormat.Compatibility compatibility;
        try {
            var min = format(pack.get("min_format"), 0);
            var max = format(pack.get("max_format"), Integer.MAX_VALUE);
            Integer primary = pack.get("pack_format") == null ? null : integer(pack.get("pack_format"));
            compatibility = PackFormat.validatePack(min, max, primary, range(pack.get("supported_formats"))).compatibility();
        } catch (IllegalArgumentException ex) {
            logs.add(new PackOrder.Line(WARN, FALLBACK + exceptionLine(ex)));
            compatibility = PackFormat.Compatibility.UNKNOWN;
        }
        try {
            int features = root.containsKey("features") ? features(root.get("features")) : 0;
            var overlays = root.containsKey("overlays") ? overlays(root.get("overlays"), logs) : List.<String>of();
            return new Result(Optional.of(new PackMetadata(description, compatibility, features, overlays)), logs);
        } catch (IllegalArgumentException ex) {
            return failed(id, ex, logs);
        }
    }

    private static Result missing(String id, List<PackOrder.Line> logs) {
        logs.add(new PackOrder.Line(WARN, "Missing metadata in pack " + id));
        return empty(logs);
    }

    private static Result failed(String id, IllegalArgumentException ex, List<PackOrder.Line> logs) {
        logs.add(new PackOrder.Line(WARN, "Failed to read pack " + id + " metadata\n" + exceptionLine(ex)));
        return empty(logs);
    }

    private static Result empty(List<PackOrder.Line> logs) {
        return new Result(Optional.empty(), logs);
    }

    private static String exceptionLine(IllegalArgumentException ex) {
        return (ex instanceof NumberFormatException ? "java.lang.NumberFormatException: "
                : "com.google.gson.JsonParseException: ") + ex.getMessage();
    }

    private static String endOfInput(String text) {
        int line = 1, start = text.startsWith("\ufeff") ? 1 : 0;
        for (int i = start; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                start = i + 1;
            }
        }
        return "com.google.gson.JsonParseException: java.io.EOFException: End of input at line " + line
                + " column " + (text.length() - start + 1) + " path $";
    }

    private static PackFormat format(Object field, int implicitMinor) {
        if (field == null) return null;
        if (field instanceof List<?> items) {
            String second = "Not a number: " + json(field, false);
            if (items.isEmpty()) throw either("List is too short: 0, expected range [1-256]", second);
            if (items.size() > 256) throw either("List is too long: " + items.size() + ", expected range [1-256]", second);
            int major = 0, minor = implicitMinor;
            for (int i = 0; i < items.size(); i++) {
                int part;
                try { part = nonNegative(items.get(i)); }
                catch (NumberFormatException thrown) { throw thrown; }
                catch (IllegalArgumentException ex) { throw either(ex.getMessage(), second); }
                if (i == 0) major = part;
                if (i == 1) minor = part;
            }
            return new PackFormat(major, minor);
        }
        try { return new PackFormat(nonNegative(field), implicitMinor); }
        catch (NumberFormatException thrown) { throw thrown; }
        catch (IllegalArgumentException ex) { throw either("Not a json array: " + json(field, false), ex.getMessage()); }
    }

    private static PackFormat.MajorRange range(Object field) {
        if (field == null) return null;
        int min, max;
        if (field instanceof List<?> items) {
            if (items.size() != 2) throw new IllegalArgumentException("Input is not a list of 2 elements");
            min = integer(items.get(0));
            max = integer(items.get(1));
        } else if (field instanceof Map<?, ?> map) {
            min = integer(needed(map, "min_inclusive"));
            max = integer(needed(map, "max_inclusive"));
        } else {
            min = max = integer(field);
        }
        if (min > max) throw new IllegalArgumentException("min_inclusive must be less than or equal to max_inclusive");
        return new PackFormat.MajorRange(min, max);
    }

    private static int nonNegative(Object value) {
        int n = integer(value);
        if (n < 0) throw new IllegalArgumentException("Value must be non-negative: " + n);
        return n;
    }

    private static int integer(Object value) {
        if (value instanceof Boolean b) return b ? 1 : 0;
        if (!(value instanceof NumberToken token)) throw new IllegalArgumentException("Not a number: " + json(value, false));
        String raw = token.text();
        try {
            return (int)Long.parseLong(raw);
        } catch (NumberFormatException notLong) {
            try {
                var decimal = new BigDecimal(raw);
                if (decimal.scale() > -10_000 && decimal.scale() < 10_000) return decimal.intValue();
            } catch (NumberFormatException notDecimal) {
                // use the original codec's diagnostic below
            }
            throw new NumberFormatException("Number has unsupported scale: " + raw);
        }
    }

    private static int features(Object value) {
        var unknown = new HashSet<PackFeatures.Id>();
        int bits = 0;
        for (Object item : array(needed(object(value), "enabled"))) {
            String text = string(item);
            int colon = text.indexOf(':');
            String namespace = colon <= 0 ? "minecraft" : text.substring(0, colon);
            String path = colon < 0 ? text : text.substring(colon + 1);
            var id = new PackFeatures.Id(namespace, path);
            String error = null;
            if (namespace.equals("..") || !namespace.matches("[a-z0-9_.-]+"))
                error = "Non [a-z0-9_.-] character in namespace of identifier: ";
            else if (!path.matches("[a-z0-9/._-]*"))
                error = "Non [a-z0-9/._-] character in path of location: ";
            if (error != null)
                throw new IllegalArgumentException("Not a valid resource location: " + text + " " + escapeJava(error + id));
            int bit = PackFeatures.bit(id);
            if (bit == 0) unknown.add(id);
            bits |= bit;
        }
        if (!unknown.isEmpty()) throw new IllegalArgumentException("Unknown feature ids: " + unknown);
        return bits;
    }

    private record Overlay(PackFormat min, PackFormat max, PackFormat.MajorRange legacy, String name) {}

    private static List<String> overlays(Object value, List<PackOrder.Line> logs) {
        var entries = new ArrayList<Overlay>();
        int lowest = Integer.MAX_VALUE;
        for (Object item : array(needed(object(value), "entries"))) {
            var fields = object(item);
            var min = format(fields.get("min_format"), 0);
            var max = format(fields.get("max_format"), Integer.MAX_VALUE);
            var legacy = range(fields.get("formats"));
            String name = string(needed(fields, "directory"));
            if (name.equals("..") || !name.matches("[-_a-zA-Z0-9.]+"))
                throw new IllegalArgumentException(name + " is not accepted directory name");
            entries.add(new Overlay(min, max, legacy, name));
            if (min != null) lowest = Math.min(lowest, min.major());
            if (legacy != null) lowest = Math.min(lowest, legacy.min());
        }
        var enabled = new ArrayList<String>();
        for (Overlay overlay : entries) {
            if (overlay.min == null && overlay.max == null && overlay.legacy == null) {
                logs.add(new PackOrder.Line(WARN, "Unknown or broken overlay entry " + overlay.name));
                continue;
            }
            var bounds = PackFormat.validateOverlay(overlay.name, overlay.min, overlay.max, overlay.legacy,
                    lowest <= PackFormat.LAST_PRE_MINOR);
            if (PackFormat.CURRENT.compareTo(bounds.min()) >= 0 && PackFormat.CURRENT.compareTo(bounds.max()) <= 0)
                enabled.add(overlay.name);
        }
        return enabled;
    }

    private static Map<?, ?> object(Object value) {
        if (value instanceof Map<?, ?> map) return map;
        throw new IllegalArgumentException("Not a JSON object: " + json(value, false));
    }

    private static List<?> array(Object value) {
        if (value instanceof List<?> list) return list;
        throw new IllegalArgumentException("Not a json array: " + json(value, false));
    }

    private static Object needed(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value != null) return value;
        throw new IllegalArgumentException("No key " + key + " in MapLike[" + json(map, false) + "]");
    }

    private static String string(Object value) {
        if (value instanceof String s) return s;
        if (value instanceof NumberToken number) return number.text();
        throw new IllegalArgumentException("Not a string: " + json(value, false));
    }

    private static IllegalArgumentException either(String first, String second) {
        return new IllegalArgumentException("Failed to parse either. First: " + first + "; Second: " + second);
    }

    private static String description(Object value) {
        if (!(value instanceof String || value instanceof Map || value instanceof List)) {
            String text = json(value, false);
            throw either(either("Not a string: " + text, "Not a json array: " + text).getMessage(),
                    "Not a JSON object: " + text);
        }
        var saved = BlockSavedText.read(descriptionTag(value, 0,false));
        if (saved.error() != null) throw outsideDescription();
        return json(component(saved.tag()), true);
    }

    /** Existing passive metadata component parser, with native NBT scalar types and the
     * registry label's existing width bound. No dynamic or interactive components. */
    static Tag passiveNbtDescription(Object value){
        var saved=BlockSavedText.read(descriptionTag(value,0,true));
        if(saved.error()!=null)throw outsideDescription();
        return saved.tag();
    }

    private static Tag descriptionTag(Object value, int depth,boolean nativeNbt) {
        if (depth > 16) throw outsideDescription();
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof List<?> list && !list.isEmpty()){
            if(nativeNbt&&list.size()>256)throw outsideDescription();
            return BlockSavedText.list(list.stream().map(item -> descriptionTag(item, depth + 1,nativeNbt)).toList());
        }
        if (!(value instanceof Map<?, ?> map) || !DESCRIPTION_KEYS.containsAll(map.keySet()))
            throw outsideDescription();
        boolean literal = map.get("text") instanceof String;
        boolean translation = map.get("translate") instanceof String;
        boolean keybind = map.get("keybind") instanceof String;
        boolean sprite = map.get("sprite") instanceof String;
        if ((literal?1:0)+(translation?1:0)+(keybind?1:0)+(sprite?1:0)!=1) throw outsideDescription();
        String type=literal?"text":translation?"translatable":keybind?"keybind":"object";
        if(map.get("type")!=null&&!type.equals(map.get("type")))throw outsideDescription();
        if(map.get("object")!=null&&(!sprite||!"atlas".equals(map.get("object"))))throw outsideDescription();
        if(map.get("atlas")!=null&&!sprite)throw outsideDescription();
        var fields = new LinkedHashMap<String, Tag>();
        for (var entry : map.entrySet()) {
            String key = (String)entry.getKey();
            Object raw = entry.getValue();
            if (raw == null) continue;
            if (key.equals("extra") || key.equals("with")) {
                if (!(raw instanceof List<?> list) || (key.equals("extra") && list.isEmpty())
                        || (key.equals("with") && !translation) || (nativeNbt&&list.size()>256)) throw outsideDescription();
                fields.put(key, BlockSavedText.list(list.stream().map(child -> key.equals("with")
                        ? descriptionArgument(child,depth+1,nativeNbt) : descriptionTag(child, depth + 1,nativeNbt)).toList()));
            } else if (FLAGS.contains(key)) {
                if (!(raw instanceof Boolean flag)) throw outsideDescription();
                fields.put(key, new ByteTag((byte)(flag ? 1 : 0)));
            } else if(key.equals("shadow_color")) {
                fields.put(key,shadowColor(raw));
            } else if(key.equals("fallback")&&sprite) {
                fields.put(key,descriptionTag(raw,depth+1,nativeNbt));
            } else {
                if (!(raw instanceof String s) || (key.equals("fallback") && !translation)) throw outsideDescription();
                fields.put(key, new StringTag(s));
            }
        }
        return new CompoundTag(fields);
    }

    /** Keep integral arguments numeric, booleans boolean, and never evaluate keybinds or atlas sprites.
     * Non-integral arguments still refuse instead of inventing native float formatting. */
    private static Tag descriptionArgument(Object value,int depth,boolean nativeNbt) {
        if(depth>16)throw outsideDescription();
        if(value instanceof Boolean b)return new ByteTag((byte)(b?1:0));
        if(value instanceof NumberToken number){
            try{
                var decimal=new BigDecimal(number.text());
                if(decimal.scale()<=-10000||decimal.scale()>=10000)throw outsideDescription();
                long n=decimal.longValueExact();
                if(nativeNbt){
                    if(n>=Byte.MIN_VALUE&&n<=Byte.MAX_VALUE)return new ByteTag((byte)n);
                    if(n>=Short.MIN_VALUE&&n<=Short.MAX_VALUE)return new ShortTag((short)n);
                    if(n>=Integer.MIN_VALUE&&n<=Integer.MAX_VALUE)return new IntTag((int)n);
                }
                return new LongTag(n);
            }catch(ArithmeticException|NumberFormatException invalid){throw outsideDescription();}
        }
        return descriptionTag(value,depth,nativeNbt);
    }
    private static Tag shadowColor(Object raw) {
        if(raw instanceof NumberToken||raw instanceof Boolean)return new IntTag(integer(raw));
        if(!(raw instanceof List<?> channels)||channels.size()!=4)throw outsideDescription();
        var tags=new ArrayList<Tag>(4);
        for(Object channel:channels){
            if(!(channel instanceof NumberToken number))throw outsideDescription();
            float value=Float.parseFloat(number.text());
            if(!Float.isFinite(value)||Math.abs(value)>1_000_000)throw outsideDescription();
            tags.add(new FloatTag(value));
        }
        return BlockSavedText.list(tags);
    }

    private static Object component(Tag tag) {
        if (tag instanceof StringTag s) return s.value();
        if (tag instanceof ByteTag b) return b.value() != 0;
        if (tag instanceof IntTag i) return new NumberToken(Integer.toString(i.value()));
        if (tag instanceof LongTag l) return new NumberToken(Long.toString(l.value()));
        if (tag instanceof ListTag list)
            return list.elements().stream().map(BlockSavedText::unwrap).map(PackMetadata::component).toList();
        if (tag instanceof CompoundTag map) {
            var ordered = new LinkedHashMap<String, Object>();
            for (String key : List.of("text", "translate", "keybind", "atlas", "sprite", "fallback", "with", "extra", "color", "shadow_color", "bold", "italic",
                    "underlined", "strikethrough", "obfuscated", "insertion", "font")) {
                if (map.children().containsKey(key)) ordered.put(key, component(map.children().get(key)));
            }
            return ordered;
        }
        throw outsideDescription();
    }

    private static UnsupportedOperationException outsideDescription() {
        return new UnsupportedOperationException("outside the detached pack description subset");
    }

    private static String json(Object value, boolean component) {
        if (value == null || value instanceof Boolean) return String.valueOf(value);
        if (value instanceof NumberToken n) return n.text();
        if (value instanceof String s) return quote(s, component);
        if (value instanceof List<?> list)
            return "[" + String.join(",", list.stream().map(v -> json(v, component)).toList()) + "]";
        if (value instanceof Map<?, ?> map) {
            var fields = new ArrayList<String>();
            map.forEach((key, v) -> fields.add(quote((String)key, component) + ":" + json(v, component)));
            return "{" + String.join(",", fields) + "}";
        }
        throw new AssertionError(value);
    }

    private static String quote(String value, boolean component) {
        var out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c == '\n') out.append("\\n");
            else if (component && c == '\t') out.append("\\t");
            else if (component && c == '\r') out.append("\\r");
            else if (component && c == '\b') out.append("\\b");
            else if (component && c == '\f') out.append("\\f");
            else if (c < 0x20 || component && (c == '\u2028' || c == '\u2029')) appendHex(out, c, false);
            else out.append(c);
        }
        return out.append('"').toString();
    }

    private static String escapeJava(String value) {
        var out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c == '\n') out.append("\\n");
            else if (c == '\t') out.append("\\t");
            else if (c == '\r') out.append("\\r");
            else if (c == '\b') out.append("\\b");
            else if (c == '\f') out.append("\\f");
            else if (c < 0x20 || c > 0x7f) appendHex(out, c, true);
            else out.append(c);
        }
        return out.toString();
    }

    private static void appendHex(StringBuilder out, char c, boolean upper) {
        String digits = upper ? "0123456789ABCDEF" : "0123456789abcdef";
        out.append("\\u");
        for (int shift = 12; shift >= 0; shift -= 4) out.append(digits.charAt((c >>> shift) & 15));
    }
}
