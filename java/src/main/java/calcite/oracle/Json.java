package calcite.oracle;

import java.math.BigDecimal;
import calcite.data.JsonReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON for the rig contract. Integers remain signed longs; decimals use BigDecimal. */
final class Json {
    private Json() {}

    static Object parse(String text) { return JsonReader.parseFrame(text); }

    static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException("expected object");
        var copy = new LinkedHashMap<String, Object>();
        for (var item : map.entrySet()) {
            if (!(item.getKey() instanceof String key)) throw new IllegalArgumentException("non-string key");
            copy.put(key, item.getValue());
        }
        return copy;
    }

    static String stringify(Object value) {
        return stringify(value, false);
    }

    static String stringifyStableComponent(Object sortedValue) {
        return stringify(sortedValue, true);
    }

    private static String stringify(Object value, boolean component) {
        var out = new StringBuilder();
        write(out, value, component);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value, boolean component) {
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
                        if (c < 0x20 || (component ? c == '\u2028' || c == '\u2029' : Character.isSurrogate(c))) {
                            out.append("\\u");
                            for (int shift = 12; shift >= 0; shift -= 4)
                                out.append("0123456789abcdef".charAt((c >> shift) & 15));
                        } else out.append(c);
                    }
                }
            }
            out.append('"');
        } else if (value instanceof Double d && Double.doubleToRawLongBits(d) == Long.MIN_VALUE) {
            out.append("-0.0");
        } else if (value instanceof JsonReader.NumberToken number) {
            out.append(number.text());
        } else if (value == null || value instanceof Boolean || value instanceof Long || value instanceof Integer || value instanceof BigDecimal) {
            out.append(value);
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean separated = false;
            for (var item : map.entrySet()) {
                if (separated) out.append(',');
                separated = true;
                write(out, item.getKey(), component);
                out.append(':');
                write(out, item.getValue(), component);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            boolean separated = false;
            for (var item : list) {
                if (separated) out.append(',');
                separated = true;
                write(out, item, component);
            }
            out.append(']');
        } else throw new IllegalArgumentException("unsupported JSON value " + value.getClass());
    }
}
