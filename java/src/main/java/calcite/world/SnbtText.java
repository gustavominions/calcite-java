package calcite.world;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Bounded textual NBT for block-state compounds: tagged numbers, strings, nested compounds,
 * lists and typed arrays. The binary NBT codec has a separate budget and representation.
 */
final class SnbtText {
    private SnbtText() {}
    private static final int MAX_DEPTH = 64, MAX_NODES = 65_536, MAX_INPUT = 1 << 20;
    private static final Pattern UNQUOTED = Pattern.compile("[0-9A-Za-z_.+-]+");
    private static final Pattern INTEGER = Pattern.compile("[+-]?(?:(?:0[xX][0-9A-Fa-f_]+)|(?:0[bB][01_]+)|[0-9_]+)[bBsSiIlL]?");
    private static final Pattern REAL = Pattern.compile("[+-]?(?:[0-9_]+(?:\\.[0-9_]*)?|\\.[0-9_]+)(?:[eE][+-]?[0-9_]+)?[fFdD]?");

    sealed interface Value permits Text, Number, Compound, Sequence {}
    record Text(String value) implements Value {}
    record Number(java.lang.Number value, char kind) implements Value {}
    record Compound(Map<String, Value> entries) implements Value {
        Compound { entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries)); }
    }
    record Sequence(List<Value> values, char arrayKind) implements Value {
        Sequence { values = List.copyOf(values); }
    }
    record Read(Compound compound, int end) {}

    static final class SyntaxError extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        SyntaxError(String text, int position, String reason) {
            super(reason + " at position " + position + ": " + (position > 10 ? "..." : "")
                    + text.substring(Math.max(0, position - 10), position) + "<--[HERE]");
        }
    }

    static Compound compound(String text) {
        var reader = new Reader(text, 0);
        reader.space();
        var result = reader.compound(0);
        reader.space();
        if (reader.more()) throw reader.error("Trailing data after first value");
        return result;
    }

    static Read compoundAt(String text, int from) {
        var reader = new Reader(text, from);
        return new Read(reader.compound(0), reader.at);
    }

    static String render(Value value) {
        var output = new StringBuilder();
        render(output, value);
        return output.toString();
    }

    private static void render(StringBuilder out, Value value) {
        switch (value) {
            case Text t -> quote(out, t.value());
            case Number n -> {
                out.append(n.value());
                if (n.kind() != 'i') out.append(n.kind() == 'l' ? 'L' : n.kind());
            }
            case Compound compound -> {
                out.append('{');
                boolean first = true;
                for (var entry : new TreeMap<>(compound.entries()).entrySet()) {
                    if (!first) out.append(',');
                    first = false;
                    if (UNQUOTED.matcher(entry.getKey()).matches()) out.append(entry.getKey());
                    else quote(out, entry.getKey());
                    out.append(':');
                    render(out, entry.getValue());
                }
                out.append('}');
            }
            case Sequence sequence -> {
                out.append('[');
                if (sequence.arrayKind() != 0) out.append(Character.toUpperCase(sequence.arrayKind())).append(';');
                boolean first = true;
                for (var item : sequence.values()) {
                    if (!first) out.append(',');
                    first = false;
                    if (sequence.arrayKind() != 0 && item instanceof Number n) {
                        out.append(n.value());
                        if (sequence.arrayKind() == 'b' || sequence.arrayKind() == 'l') {
                            out.append(Character.toUpperCase(sequence.arrayKind()));
                        }
                    } else {
                        render(out, item);
                    }
                }
                out.append(']');
            }
        }
    }

    static void quote(StringBuilder out, String value) {
        char mark = '"';
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\'') {
                if (c == '"') mark = '\'';
                break;
            }
        }
        out.append(mark);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> {
                    if (c == mark || c == '\\') out.append('\\');
                    if (c < 32) {
                        String hex = Integer.toHexString(c);
                        out.append("\\u").append("0000", 0, 4 - hex.length()).append(hex);
                    } else out.append(c);
                }
            }
        }
        out.append(mark);
    }

    static boolean unquoted(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                || c == '_' || c == '.' || c == '-' || c == '+';
    }

    private static final class Reader {
        final String text;
        int at, nodes;
        Reader(String text, int start) {
            if (text.length() > MAX_INPUT) throw new IllegalArgumentException("SNBT exceeds input budget");
            this.text = text;
            this.at = start;
        }
        boolean more() { return at < text.length(); }
        char peek() { return more() ? text.charAt(at) : 0; }
        void space() { while (more() && Character.isWhitespace(peek())) at++; }
        boolean take(char c) {
            if (more() && peek() == c) { at++; return true; }
            return false;
        }
        SyntaxError error(String reason) { return new SyntaxError(text, at, reason); }
        void expect(char c) {
            if (!take(c)) throw error("Expected literal " + c);
        }
        void enter(int depth) {
            if (depth > MAX_DEPTH || ++nodes > MAX_NODES) throw error("SNBT exceeds nesting or value budget");
        }

        Compound compound(int depth) {
            enter(depth);
            expect('{');
            space();
            var out = new LinkedHashMap<String, Value>();
            while (!take('}')) {
                int start = at;
                String key = peek() == '"' || peek() == '\'' ? quoted() : unquote();
                if (key.isEmpty()) {
                    if (at == start) throw error("Expected literal }");
                    throw error("Expected non-empty key");
                }
                space();
                expect(':');
                space();
                out.put(key, value(depth + 1));
                space();
                if (!take(',')) {
                    expect('}');
                    break;
                }
                space();
            }
            return new Compound(out);
        }

        private Value value(int depth) {
            if (peek() == '{') return compound(depth);
            if (peek() == '[') return list(depth);
            enter(depth);
            if (peek() == '"' || peek() == '\'') return new Text(quoted());
            String token = unquote();
            if (token.isEmpty()) throw error("Expected value");
            if (token.equalsIgnoreCase("true")) return new Number((byte) 1, 'b');
            if (token.equalsIgnoreCase("false")) return new Number((byte) 0, 'b');
            char first = token.charAt(0);
            if (first == '+' || first == '-' || first == '.' || Character.isDigit(first)) {
                try { return numeric(token); }
                catch (NumberFormatException e) { throw error("Invalid number"); }
            }
            return new Text(token);
        }

        private Sequence list(int depth) {
            enter(depth);
            expect('[');
            space();
            char array = 0;
            if (peek() == 'B' || peek() == 'I' || peek() == 'L') {
                int before = at;
                char candidate = peek();
                at++;
                space();
                if (take(';')) array = Character.toLowerCase(candidate);
                else at = before;
            }
            space();
            if (peek() == '}') throw error("Expected literal B");
            var out = new ArrayList<Value>();
            while (!take(']')) {
                Value element = value(depth + 1);
                if (array != 0) {
                    if (!(element instanceof Number n)) throw error("Expected number");
                    long number = n.value().longValue();
                    if (n.kind() == 'f' || n.kind() == 'd'
                            || (array == 'b' && (number < Byte.MIN_VALUE || number > Byte.MAX_VALUE))
                            || (array == 'i' && (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE))) {
                        throw error("Invalid array element type");
                    }
                    element = switch (array) {
                        case 'b' -> new Number((byte) number, 'b');
                        case 'i' -> new Number((int) number, 'i');
                        default -> new Number(number, 'l');
                    };
                }
                out.add(element);
                space();
                if (!take(',')) {
                    expect(']');
                    break;
                }
                space();
            }
            return new Sequence(out, array);
        }

        private String unquote() {
            int start = at;
            while (more() && unquoted(peek())) at++;
            return text.substring(start, at);
        }

        private String quoted() {
            char quote = text.charAt(at++);
            var out = new StringBuilder();
            while (more()) {
                char c = text.charAt(at++);
                if (c == quote) return out.toString();
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (!more()) break;
                char escaped = text.charAt(at++);
                switch (escaped) {
                    case '"', '\'', '\\' -> out.append(escaped);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (at + 4 > text.length()) throw error("Invalid Unicode escape");
                        try { out.append((char) Integer.parseInt(text, at, at + 4, 16)); }
                        catch (NumberFormatException e) { throw error("Invalid Unicode escape"); }
                        at += 4;
                    }
                    default -> throw error("Invalid string escape");
                }
            }
            throw error("Expected end of string");
        }
    }

    private static Number numeric(String token) {
        if (INTEGER.matcher(token).matches()) {
            int start = token.charAt(0) == '+' || token.charAt(0) == '-' ? 1 : 0;
            boolean hex = token.regionMatches(true, start, "0x", 0, 2);
            // A bare 0b/0B is zero with a byte suffix, not a binary radix marker.
            boolean binary = token.length() > start + 2 && token.regionMatches(true, start, "0b", 0, 2);
            char last = Character.toLowerCase(token.charAt(token.length() - 1));
            // In hexadecimal a trailing b is a digit, not a byte suffix.
            boolean suffix = last == 's' || last == 'i' || last == 'l' || last == 'b' && !hex;
            char kind = suffix ? last : 'i';
            int radix = hex ? 16 : binary ? 2 : 10;
            int end = suffix ? token.length() - 1 : token.length();
            String digits = token.substring(start + (radix == 10 ? 0 : 2), end).replace("_", "");
            long n = Long.parseLong((token.charAt(0) == '-' ? "-" : "") + digits, radix);
            return switch (kind) {
                case 'b' -> {
                    if (n < Byte.MIN_VALUE || n > Byte.MAX_VALUE) throw new NumberFormatException(token);
                    yield new Number((byte) n, kind);
                }
                case 's' -> {
                    if (n < Short.MIN_VALUE || n > Short.MAX_VALUE) throw new NumberFormatException(token);
                    yield new Number((short) n, kind);
                }
                case 'l' -> new Number(n, kind);
                default -> {
                    if (n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) throw new NumberFormatException(token);
                    yield new Number((int) n, 'i');
                }
            };
        }
        if (!REAL.matcher(token).matches()) throw new NumberFormatException(token);
        String value = token.replace("_", "");
        char last = Character.toLowerCase(value.charAt(value.length() - 1));
        if (last == 'f') return new Number(Float.parseFloat(value), 'f');
        return new Number(Double.parseDouble(value), 'd');
    }
}
