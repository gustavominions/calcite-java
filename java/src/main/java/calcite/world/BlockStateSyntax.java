package calcite.world;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;

/** Block identifiers, properties and optional block-entity compound as read by a command. */
public final class BlockStateSyntax {
    private BlockStateSyntax() {}
    public record Parsed(int state, Map<String, String> given, String blockEntitySnbt, int cursor) {}

    public static Parsed parse(VanillaWorldRegistries registry, String text, boolean readNbt) {
        var reader = new Reader(text);
        if (reader.peek() == '#') throw reader.error("Tags aren't allowed here; only actual blocks are");
        int initial = reader.at;
        String id = reader.readIdentifier();
        var block = registry.definedBlock(id);
        if (block == null) throw reader.fail(initial, "Unknown block type '" + id + "'");
        var properties = block.props();
        var positions = block.indices(block.defaultOffset());
        boolean[] supplied = new boolean[properties.length];
        if (reader.take('[')) {
            reader.space();
            while (reader.more() && reader.peek() != ']') {
                reader.space();
                int keyAt = reader.at;
                String key = reader.readString();
                int index = -1;
                for (int i = 0; i < properties.length; i++) {
                    if (properties[i].name().equals(key)) { index = i; break; }
                }
                if (index < 0) throw reader.fail(keyAt, "Block " + id + " does not have property '" + key + "'");
                if (supplied[index]) {
                    throw reader.fail(keyAt, "Property '" + key + "' can only be set once for block " + id);
                }
                reader.space();
                if (!reader.take('=')) throw reader.error("Expected value for property '" + key + "' on block " + id);
                reader.space();
                int valueAt = reader.at;
                String value = reader.readString();
                int choice = properties[index].index(value);
                if (choice < 0) {
                    throw reader.fail(valueAt, "Block " + id + " does not accept '" + value + "' for " + key + " property");
                }
                supplied[index] = true;
                positions[index] = choice;
                reader.space();
                if (reader.more() && !reader.take(',')) {
                    if (reader.peek() != ']') throw reader.error("Expected closing ] for block state properties");
                    break;
                }
            }
            if (!reader.take(']')) throw reader.error("Expected closing ] for block state properties");
        }

        int offset = 0;
        var given = new LinkedHashMap<String, String>();
        for (int i = 0; i < properties.length; i++) {
            var property = properties[i];
            if (supplied[i]) given.put(property.name(), property.options()[positions[i]]);
            offset = offset * property.options().length + positions[i];
        }
        String nbt = null;
        if (readNbt && reader.peek() == '{') {
            var value = SnbtText.compoundAt(text, reader.at);
            nbt = SnbtText.render(value.compound());
            reader.at = value.end();
        }
        return new Parsed(block.first() + offset, Collections.unmodifiableMap(given), nbt, reader.at);
    }

    /** Resolve a complete stock state for the ABI; empty means a syntactically valid unknown block. */
    public static OptionalInt resolveAbi(VanillaWorldRegistries registry, String text) {
        var reader = new Reader(text);
        String id = reader.readIdentifier();
        if (reader.more() && reader.peek() != '[') throw reader.error("Expected block properties");
        if (registry.definedBlock(id) == null) {
            if (id.endsWith(":")) throw reader.error("Expected block identifier");
            return OptionalInt.empty();
        }
        var parsed = parse(registry, text, false);
        if (parsed.cursor() != text.length()) throw reader.fail(parsed.cursor(), "Trailing block state input");
        return OptionalInt.of(parsed.state());
    }

    /** Decode a block state's palette compound, keeping defaults for unknown properties. */
    public static int decodePalette(VanillaWorldRegistries registry, String snbt) {
        var palette = SnbtText.compound(snbt).entries();
        if (!(palette.get("id") instanceof SnbtText.Text name)) return 0;
        String normalized = identifier(name.value());
        if (normalized == null) return 0;
        var block = registry.definedBlock(normalized);
        if (block == null) return 0;
        if (!(palette.get("properties") instanceof SnbtText.Compound compounds)) {
            return block.first() + block.defaultOffset();
        }
        var positions = block.indices(block.defaultOffset());
        int offset = 0;
        var properties = block.props();
        for (int i = 0; i < properties.length; i++) {
            var property = properties[i];
            if (compounds.entries().get(property.name()) instanceof SnbtText.Text value) {
                int decoded = property.index(value.value());
                if (decoded >= 0) positions[i] = decoded;
            }
            offset = offset * property.options().length + positions[i];
        }
        return block.first() + offset;
    }

    /** The full-state form writes every property even when the state is the block's default. */
    public static String encodeFull(VanillaWorldRegistries registry, int state) {
        var block = registry.blockAt(state);
        var props = block.props();
        var tag = new LinkedHashMap<String, SnbtText.Value>();
        tag.put("id", new SnbtText.Text(block.name()));
        if (props.length != 0) {
            var positions = block.indices(state - block.first());
            var values = new LinkedHashMap<String, SnbtText.Value>();
            for (int i = 0; i < positions.length; i++) {
                values.put(props[i].name(), new SnbtText.Text(props[i].options()[positions[i]]));
            }
            tag.put("properties", new SnbtText.Compound(values));
        }
        return SnbtText.render(new SnbtText.Compound(tag));
    }

    private static boolean commonIdUnit(char c) {
        return c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '.' || c == '-';
    }

    private static String identifier(String raw) {
        int colon = raw.indexOf(':');
        String namespace = colon <= 0 ? "minecraft" : raw.substring(0, colon);
        String path = colon < 0 ? raw : raw.substring(colon + 1);
        if (namespace.equals("..")) return null;
        for (int i = 0; i < namespace.length(); i++) if (!commonIdUnit(namespace.charAt(i))) return null;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c != '/' && !commonIdUnit(c)) return null;
        }
        return namespace + ":" + path;
    }

    private static final class Reader {
        final String input;
        int at;
        Reader(String input) { this.input = input; }
        boolean more() { return at < input.length(); }
        char peek() { return more() ? input.charAt(at) : 0; }
        boolean take(char wanted) {
            if (more() && peek() == wanted) { at++; return true; }
            return false;
        }
        void space() { while (more() && Character.isWhitespace(peek())) at++; }
        SnbtText.SyntaxError error(String message) { return fail(at, message); }
        SnbtText.SyntaxError fail(int cursor, String message) { return new SnbtText.SyntaxError(input, cursor, message); }

        String readIdentifier() {
            int start = at;
            while (more() && (commonIdUnit(peek()) || peek() == ':' || peek() == '/')) at++;
            String value = identifier(input.substring(start, at));
            if (value == null) throw fail(start, "Invalid ID");
            return value;
        }

        String readString() {
            char quote = peek();
            if (quote != '"' && quote != '\'') {
                int start = at;
                while (more() && SnbtText.unquoted(peek())) at++;
                return input.substring(start, at);
            }
            at++;
            var name = new StringBuilder();
            while (more()) {
                char c = input.charAt(at++);
                if (c == quote) return name.toString();
                if (c == '\\') {
                    if (!more()) break;
                    int escapedAt = at;
                    c = input.charAt(at++);
                    if (c != quote && c != '\\') {
                        throw fail(escapedAt, "Invalid escape sequence '" + c + "' in quoted string");
                    }
                }
                name.append(c);
            }
            throw error("Unclosed quoted string");
        }
    }
}
