// Port of src/java/properties.calx at Calcite 2246d81. See ../../../../../LICENSE.
package calcite.config;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Ordered settings properties, with the same text and UTF-16 edge cases as Calcite. */
public final class OrderedProperties {
    private final LinkedHashMap<String, String> values = new LinkedHashMap<>();
    private static final String HEX = "0123456789ABCDEF";

    public record Entry(String key, String value) {}
    public record Decoded(OrderedProperties properties, boolean latin1Fallback) {}

    public static Decoded decode(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalidUtf8) {
            return new Decoded(parse(new String(bytes, StandardCharsets.ISO_8859_1)), true);
        }
        return new Decoded(parse(text), false);
    }

    public static OrderedProperties parse(String text) {
        var properties = new OrderedProperties();
        var lines = new Lines(Objects.requireNonNull(text));
        for (String line; (line = lines.next()) != null; ) properties.addLine(line);
        return properties;
    }

    public String get(String key) { return values.get(key); }
    public void set(String key, String value) { values.put(Objects.requireNonNull(key), Objects.requireNonNull(value)); }
    public void remove(String key) { values.remove(key); }
    public int size() { return values.size(); }
    public List<Entry> entries() {
        return values.entrySet().stream().map(e -> new Entry(e.getKey(), e.getValue())).toList();
    }

    private void addLine(String line) {
        int keyEnd = 0;
        while (keyEnd < line.length()) {
            char ch = line.charAt(keyEnd);
            if (ch == '\\') { keyEnd = Math.min(keyEnd + 2, line.length()); continue; }
            if (ch == '=' || ch == ':' || whitespace(ch)) break;
            keyEnd++;
        }
        int valueStart = skipSpaces(line, keyEnd);
        if (valueStart < line.length() && (line.charAt(valueStart) == '=' || line.charAt(valueStart) == ':'))
            valueStart = skipSpaces(line, valueStart + 1);
        set(unescape(line.substring(0, keyEnd)), unescape(line.substring(valueStart)));
    }

    private static int skipSpaces(String s, int at) {
        while (at < s.length() && whitespace(s.charAt(at))) at++;
        return at;
    }

    private static boolean whitespace(char ch) { return ch == ' ' || ch == '\t' || ch == '\f'; }

    private static final class Lines {
        private final String input;
        private int at;
        Lines(String input) { this.input = input; }

        String next() {
            var line = new StringBuilder();
            boolean skipSpace = true, continued = false, backslash = false, skipLf = false;
            for (;;) {
                if (skipLf) {
                    skipLf = false;
                    if (at < input.length() && input.charAt(at) == '\n') { at++; continue; }
                }
                if (at == input.length()) {
                    if (line.isEmpty()) return null;
                    if (backslash) line.setLength(line.length() - 1);
                    return line.toString();
                }
                char ch = input.charAt(at++);
                boolean newline = ch == '\n' || ch == '\r';
                if (skipSpace) {
                    if (whitespace(ch) || (!continued && newline)) continue;
                    skipSpace = false;
                    continued = false;
                }
                if (line.isEmpty() && (ch == '#' || ch == '!')) {
                    while (at < input.length() && input.charAt(at) != '\n' && input.charAt(at) != '\r') at++;
                    if (at < input.length() && input.charAt(at) == '\r') at++;
                    if (at < input.length() && input.charAt(at) == '\n') at++;
                    skipSpace = true;
                    continue;
                }
                if (!newline) {
                    line.append(ch);
                    backslash = ch == '\\' && !backslash;
                    continue;
                }
                if (line.isEmpty()) { skipSpace = true; continue; }
                if (at == input.length() || !backslash) {
                    if (backslash) line.setLength(line.length() - 1);
                    return line.toString();
                }
                line.setLength(line.length() - 1);
                skipSpace = true;
                continued = true;
                backslash = false;
                skipLf = ch == '\r';
            }
        }
    }

    private static String unescape(String text) {
        var out = new StringBuilder(text.length());
        for (int i = 0; i < text.length();) {
            char ch = text.charAt(i++);
            if (ch != '\\') { out.append(ch); continue; }
            if (i == text.length()) break;
            ch = text.charAt(i++);
            switch (ch) {
                case 'u' -> {
                    char unit = hex4(text, i);
                    i += 4;
                    if (Character.isHighSurrogate(unit) && i + 6 <= text.length()
                            && text.charAt(i) == '\\' && text.charAt(i + 1) == 'u') {
                        char low = hex4(text, i + 2);
                        if (Character.isLowSurrogate(low)) {
                            out.append(unit).append(low);
                            i += 6;
                            break;
                        }
                    }
                    out.append(Character.isSurrogate(unit) ? '\ufffd' : unit);
                }
                case 't' -> out.append('\t');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 'f' -> out.append('\f');
                default -> out.append(ch);
            }
        }
        return out.toString();
    }

    private static char hex4(String text, int i) {
        int value = 0;
        for (int end = i + 4; i < end; i++) {
            if (i == text.length()) throw malformed();
            char ch = text.charAt(i);
            int digit = ch >= '0' && ch <= '9' ? ch - '0' :
                    ch >= 'a' && ch <= 'f' ? ch - 'a' + 10 :
                    ch >= 'A' && ch <= 'F' ? ch - 'A' + 10 : -1;
            if (digit < 0) throw malformed();
            value = (value << 4) | digit;
        }
        return (char) value;
    }

    private static IllegalArgumentException malformed() {
        return new IllegalArgumentException("Malformed \\uxxxx encoding.");
    }

    /** Locale-independent ordering and LF line endings; the caller supplies the date. */
    public String store(String comments, String date) {
        var out = new StringBuilder();
        if (comments != null) comments(out, comments);
        out.append('#').append(Objects.requireNonNull(date)).append('\n');
        for (String key : values.keySet().stream().sorted().toList()) {
            escape(out, key, true);
            out.append('=');
            escape(out, values.get(key), false);
            out.append('\n');
        }
        return out.toString();
    }

    private static void escape(StringBuilder out, String text, boolean key) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '\\', '=', ':', '#', '!' -> out.append('\\').append(ch);
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\f' -> out.append("\\f");
                default -> {
                    if (ch == ' ' && (i == 0 || key)) out.append('\\');
                    out.append(ch);
                }
            }
        }
    }

    private static void comments(StringBuilder out, String text) {
        out.append('#');
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch > 0xff) {
                out.append("\\u");
                for (int shift = 12; shift >= 0; shift -= 4) out.append(HEX.charAt((ch >>> shift) & 15));
            } else if (ch == '\n' || ch == '\r') {
                out.append('\n');
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                if (i + 1 == text.length() || (text.charAt(i + 1) != '#' && text.charAt(i + 1) != '!'))
                    out.append('#');
            } else out.append(ch);
        }
        out.append('\n');
    }
}
