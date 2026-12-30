package calcite.data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Optional;

/** Strict lexical JSON for frame, persisted-document, and ordinary tree readers. */
public final class JsonReader {
    /** A validated JSON number preserved for document diagnostics and version checks. */
    public record NumberToken(String text) {}

    private final String text;
    private enum Profile { FRAME, COMPONENT, DOCUMENT, TREE, TREE_FIRST_ROOT, DIRECTORY }
    private final Profile profile;
    private int cursor;

    private JsonReader(String text, Profile profile) {
        this.text = text;
        this.profile = profile;
    }

    /** Framed rig JSON rejects duplicate keys, mixed documents and overflow of signed longs. */
    public static Object parseFrame(String text) { return new JsonReader(text, Profile.FRAME).parse(); }

    /** Narrow component input preserves number lexemes and projects decoded text to Unicode scalars. */
    public static Object parseComponent(String text) { return new JsonReader(text, Profile.COMPONENT).parse(); }

    /** Match the detached component reader's UTF-16 to UTF-8 conversion. */
    public static String componentString(String text) {
        int bad = unpairedSurrogate(text, 0);
        if (bad < 0) return text;
        var repaired = new StringBuilder(text);
        repairUnpairedSurrogates(repaired, bad);
        return repaired.toString();
    }

    /**
     * Player progress document JSON, with Gson's last-key-wins policy and exact number text.
     * An empty file is null; a leading BOM and Gson's top-level null early return are supported.
     */
    public static Object parseDocument(String text) { return new JsonReader(text, Profile.DOCUMENT).parse(); }

    /** The first strict in-memory document value; empty input and a JSON null are distinct. */
    public record FirstValue(Object value) {}

    /** Pack metadata reads its first value and leaves any trailing text untouched. */
    public static Optional<FirstValue> parseFirstDocument(String text) {
        var reader = new JsonReader(text, Profile.DOCUMENT);
        if (!text.isEmpty() && text.charAt(0) == '\ufeff') reader.cursor++;
        reader.white();
        if (reader.cursor == text.length()) return Optional.empty();
        Object value = reader.value(0);
        if ((value == null || value instanceof Boolean || value instanceof NumberToken)
                && reader.cursor < text.length() && "{}[]:, \t\f\r\n".indexOf(text.charAt(reader.cursor)) < 0) {
            throw reader.error("invalid literal");
        }
        return Optional.of(new FirstValue(value));
    }

    /** One complete Calcite JSON tree: duplicate keys are last-wins and a BOM is not whitespace. */
    public static Object parseTree(String text) { return new JsonReader(text, Profile.TREE).parse(); }

    /** Same grammar as parseTree; preserve the first occurrence of each top-level member. */
    public static Object parseTreeFirstRootMembers(String text) {
        return new JsonReader(text, Profile.TREE_FIRST_ROOT).parse();
    }

    /** Native directory_canonical.parse_strict: complete JSON, decoded
     * unique names and at most 32 nested containers. No signature or
     * canonical document authority is implied by reading it. */
    public static Object parseDirectoryTree(String text){
        try{return new JsonReader(text,Profile.DIRECTORY).parse();}
        catch(DirectoryFault strict){throw strict;}
        catch(IllegalArgumentException invalid){throw new IllegalArgumentException("it isn't JSON: "+invalid.getMessage(),invalid);}
    }
    private static final class DirectoryFault extends IllegalArgumentException{
        DirectoryFault(String message){super(message);}
    }
    private static String directoryQuote(String name){
        var out=new StringBuilder("\"");
        for(int i=0;i<name.length();i++){
            char c=name.charAt(i);
            switch(c){
                case '"','\\' -> out.append('\\').append(c);
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> {if(c<0x20)out.append(String.format(java.util.Locale.ROOT,"\\u%04x",(int)c));else out.append(c);}
            }
        }
        return out.append('"').toString();
    }

    private Object parse() {
        boolean document = profile == Profile.DOCUMENT;
        if (document && !text.isEmpty() && text.charAt(0) == '\ufeff') cursor++;
        white();
        if (document && cursor == text.length()) return null;
        Object value = value(0);
        if (document && value == null) return null;
        white();
        if (cursor != text.length()) throw error("trailing input");
        return value;
    }

    private Object value(int depth) {
        if ((profile == Profile.FRAME || profile == Profile.COMPONENT) && depth > 128) throw error("too deeply nested");
        white();
        if (cursor == text.length()) throw error("missing value");
        return switch (text.charAt(cursor)) {
            case '{' -> {
                if(profile==Profile.DIRECTORY&&depth==32)throw new DirectoryFault("it nests more than 32 deep");
                if ((profile == Profile.DOCUMENT && depth == 255) || ((profile == Profile.TREE || profile == Profile.TREE_FIRST_ROOT) && depth == 64)) throw error("too deeply nested");
                cursor++;
                var out = new LinkedHashMap<String,Object>();
                white();
                if (!take('}')) {
                    do {
                        white();
                        String key = string();
                        white();
                        expect(':');
                        if(profile==Profile.DIRECTORY&&out.containsKey(key))
                            throw new DirectoryFault("an object names a member twice: "+directoryQuote(key));
                        if ((profile == Profile.FRAME || profile == Profile.COMPONENT) && out.containsKey(key))
                            throw error("duplicate object key");
                        Object member = value(depth + 1);
                        if (profile != Profile.TREE_FIRST_ROOT || depth != 0 || !out.containsKey(key)) out.put(key, member);
                        white();
                    } while (take(','));
                    expect('}');
                }
                yield out;
            }
            case '[' -> {
                if(profile==Profile.DIRECTORY&&depth==32)throw new DirectoryFault("it nests more than 32 deep");
                if ((profile == Profile.DOCUMENT && depth == 255) || ((profile == Profile.TREE || profile == Profile.TREE_FIRST_ROOT) && depth == 64)) throw error("too deeply nested");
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

    private Object number() {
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
        if (profile != Profile.FRAME) {
            if (profile == Profile.DOCUMENT && token.length() >= 1024) throw error("number too long");
            return new NumberToken(token);
        }
        try {
            if (decimal) {
                var canonical = new BigDecimal(token);
                // Float-based codecs distinguish positive and negative zero. Keep ordinary
                // decimal precision; BigDecimal alone does not preserve the sign of zero.
                if (canonical.signum() == 0 && token.startsWith("-")) return -0.0d;
                return canonical;
            }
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
            if (c == '"') {
                if (profile == Profile.DOCUMENT || profile == Profile.DIRECTORY) verifySurrogates(s);
                if (profile == Profile.COMPONENT || profile == Profile.TREE || profile == Profile.TREE_FIRST_ROOT)
                    repairUnpairedSurrogates(s, 0);
                return s.toString();
            }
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

    private static void repairUnpairedSurrogates(StringBuilder text, int from) {
        for (int bad = unpairedSurrogate(text, from); bad >= 0; bad = unpairedSurrogate(text, bad + 1))
            text.setCharAt(bad, '\ufffd');
    }

    private static int unpairedSurrogate(CharSequence text, int from) {
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isSurrogate(c)) continue;
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) i++;
            else return i;
        }
        return -1;
    }

    private void verifySurrogates(CharSequence value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i)))
                    throw error("unpaired high surrogate");
            } else if (Character.isLowSurrogate(c)) throw error("unpaired low surrogate");
        }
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

}
