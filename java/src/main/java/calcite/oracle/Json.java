package calcite.oracle;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON for the rig contract. Integers remain signed longs; decimals use BigDecimal. */
final class Json {
    private static final int MAX_DEPTH = 128;
    private final String text;
    private int cursor;

    private Json(String text) { this.text = text; }

    static Object parse(String text) {
        var parser = new Json(text);
        var value = parser.value(0);
        parser.white();
        if (parser.cursor != text.length()) throw parser.error("trailing input");
        return value;
    }

    static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException("expected object");
        var copy = new LinkedHashMap<String, Object>();
        for (var item : map.entrySet()) {
            if (!(item.getKey() instanceof String key)) throw new IllegalArgumentException("non-string key");
            copy.put(key, item.getValue());
        }
        return copy;
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH) throw error("too deeply nested");
        white();
        if (cursor == text.length()) throw error("missing value");
        return switch (text.charAt(cursor)) {
            case '{' -> {
                cursor++;
                var out = new LinkedHashMap<String,Object>();
                white();
                if (!take('}')) {
                    do {
                        white();
                        String key = string();
                        white();
                        expect(':');
                        if (out.containsKey(key)) throw error("duplicate object key");
                        out.put(key, value(depth + 1));
                        white();
                    } while (take(','));
                    expect('}');
                }
                yield out;
            }
            case '[' -> {
                cursor++;
                var out = new ArrayList<>();
                white();
                if (!take(']')) {
                    do {
                        out.add(value(depth + 1));
                        white();
                    } while (take(','));
                    expect(']');
                }
                yield out;
            }
            case '"' -> string();
            case 't' -> literal("true", true);
            case 'f' -> literal("false", false);
            case 'n' -> literal("null", null);
            default -> number();
        };
    }

    private Object literal(String expected, Object result) {
        if (!text.startsWith(expected, cursor)) throw error("invalid literal");
        cursor += expected.length();
        return result;
    }

    private Number number() {
        int start = cursor;
        take('-');
        if (cursor >= text.length() || !digit(text.charAt(cursor))) throw error("expected number");
        if (!take('0')) while (cursor < text.length() && digit(text.charAt(cursor))) cursor++;
        boolean decimal = take('.');
        if (decimal) digits();
        if (take('e') || take('E')) {
            decimal = true;
            if (!take('+')) take('-');
            digits();
        }
        String token = text.substring(start, cursor);
        try {
            if (decimal) return new BigDecimal(token);
            return Long.parseLong(token);
        } catch (NumberFormatException ex) { throw error("invalid or out-of-range number"); }
    }

    private void digits() {
        if (cursor >= text.length() || !digit(text.charAt(cursor))) throw error("expected digits");
        while (cursor < text.length() && digit(text.charAt(cursor))) cursor++;
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private String string() {
        expect('"');
        var s = new StringBuilder();
        while (cursor < text.length()) {
            char c = text.charAt(cursor++);
            if (c == '"') return s.toString();
            if (c < 0x20) throw error("unescaped control character");
            if (c != '\\') {
                s.append(c);
                continue;
            }
            if (cursor == text.length()) throw error("unfinished escape");
            switch (text.charAt(cursor++)) {
                case '\\' -> s.append('\\');
                case '"' -> s.append('"');
                case '/' -> s.append('/');
                case 'b' -> s.append('\b');
                case 'f' -> s.append('\f');
                case 'n' -> s.append('\n');
                case 'r' -> s.append('\r');
                case 't' -> s.append('\t');
                case 'u' -> {
                    if (cursor + 4 > text.length()) throw error("incomplete Unicode escape");
                    int code = 0;
                    for (int i = 0; i < 4; i++) {
                        char hex = text.charAt(cursor++);
                        int d = hex < 128 ? Character.digit(hex, 16) : -1;
                        if (d < 0) throw error("invalid Unicode escape");
                        code = (code << 4) | d;
                    }
                    s.append((char)code);
                }
                default -> throw error("unknown escape");
            }
        }
        throw error("unterminated string");
    }

    private void white() {
        while (cursor < text.length() && " \n\r\t".indexOf(text.charAt(cursor)) >= 0) cursor++;
    }
    private boolean take(char c) {
        if (cursor < text.length() && text.charAt(cursor) == c) { cursor++; return true; }
        return false;
    }
    private void expect(char c) {
        if (!take(c)) throw error("expected " + c);
    }
    private IllegalArgumentException error(String reason) {
        return new IllegalArgumentException(reason + " at character " + cursor);
    }

    static String stringify(Object value) {
        var out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value instanceof String s) {
            out.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\b' -> out.append("\\b");
                    case '\f' -> out.append("\\f");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 0x20 || Character.isSurrogate(c)) {
                            out.append("\\u");
                            for (int shift = 12; shift >= 0; shift -= 4)
                                out.append("0123456789abcdef".charAt((c >> shift) & 15));
                        } else out.append(c);
                    }
                }
            }
            out.append('"');
        } else if (value == null || value instanceof Boolean || value instanceof Long || value instanceof Integer || value instanceof BigDecimal) {
            out.append(value);
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean separated = false;
            for (var item : map.entrySet()) {
                if (separated) out.append(',');
                separated = true;
                write(out, item.getKey());
                out.append(':');
                write(out, item.getValue());
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            boolean separated = false;
            for (var item : list) {
                if (separated) out.append(',');
                separated = true;
                write(out, item);
            }
            out.append(']');
        } else throw new IllegalArgumentException("unsupported JSON value " + value.getClass());
    }
}
