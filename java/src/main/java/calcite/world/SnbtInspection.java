package calcite.world;

// Detached comparison profile of pinned Calcite nbt.snbt (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bounded offline typed SNBT grammar for the comparison adapter. Alternative terminals
 * remember their furthest diagnostic, choosing the first diagnostic on a tie.
 */
final class SnbtInspection {
    private static final int MAX_TEXT = 1 << 20;
    private final String text;
    private int pos, depth, nodes, errorAt = -1;
    private String reason;

    private SnbtInspection(String text) {
        if (text.length() > MAX_TEXT)
            throw new NbtInspection.Error("CommandSyntaxException", "SNBT inspection input budget exceeded");
        this.text = text;
    }

    static Tag parse(String text, boolean compound) {
        var parser = new SnbtInspection(text);
        Tag result = parser.literal();
        if (result == null) throw parser.error(parser.reason,parser.errorAt);
        parser.skipSpace();
        if (parser.pos != text.length()) throw parser.error("Unexpected trailing data", parser.pos);
        if (compound && !(result instanceof CompoundTag)) throw parser.error("Expected compound tag",parser.pos);
        return result;
    }

    record Prefix(Tag tag, int end, String diagnostic) {}

    static Prefix prefix(String text,int start) {
        if (start<0 || start>text.length()) throw new IllegalArgumentException("invalid tag start");
        var parser=new SnbtInspection(text);
        parser.pos=start;
        Tag result=parser.literal();
        return result==null ? new Prefix(null,parser.errorAt,parser.reason) : new Prefix(result,parser.pos,null);
    }

    private NbtInspection.Error error(String detail, int cursor) {
        int position = Math.clamp(cursor,0,text.length());
        String context = (position > 10 ? "..." : "") + text.substring(Math.max(0,position-10),position);
        return new NbtInspection.Error("CommandSyntaxException",detail + " at position " + position + ": " + context + "<--[HERE]");
    }

    private void store(int at,String why) {
        if (at > errorAt) { errorAt = at; reason = why; }
    }

    private void here(String why) { store(pos,why); }

    private void skipSpace() {
        while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
    }
    private char peek() {
        int start = pos;
        skipSpace();
        char c = pos == text.length() ? 0 : text.charAt(pos);
        pos = start;
        return c;
    }
    private boolean one(char a) { return either(a,0); }

    private boolean either(char a,int b) {
        int start = pos;
        skipSpace();
        if (pos < text.length() && (text.charAt(pos) == a || (b != 0 && text.charAt(pos) == b))) {
            pos++;
            return true;
        }
        here("Expected literal " + a + (b == 0 ? "" : "|" + (char)b));
        pos = start;
        return false;
    }

    private void enter(int bracket) {
        if (depth >= NbtInspection.DEPTH) throw error(NbtInspection.tooDeep(),bracket);
        depth++;
    }

    private Tag literal() {
        if (++nodes > NbtInspection.NODES) throw error("SNBT inspection node budget exceeded",pos);
        char next = peek();
        if (numberStart(next)) {
            Tag floatTag = floating();
            if (floatTag != null) return floatTag;
            int start = pos;
            IntLiteral original = integer();
            if (original != null) {
                final Tag tag = tag(original,original.kind == 0 ? 'i' : original.kind);
                if (tag == null) pos = start;
                return tag;
            }
        }
        if (next == '"' || next == '\'') {
            String value = quoted();
            return value == null ? null : new StringTag(value);
        }
        if (next == '{') return compound();
        if (next == '[') return list();
        return builtin();
    }

    private Boolean sign() {
        if (one('+')) return false;
        if (one('-')) return true;
        return null;
    }

    private record Exponent(boolean negative,String digits) {}

    private Exponent exponent() {
        int start = pos;
        if (!either('e','E')) return null;
        boolean negative = Boolean.TRUE.equals(sign());
        String digits = numeral(10);
        if (digits == null) {
            pos = start;
            return null;
        }
        return new Exponent(negative,digits);
    }

    private Boolean floatSuffix() {
        if (either('f','F')) return true;
        if (either('d','D')) return false;
        return null;
    }

    private Tag floating() {
        int start = pos;
        boolean negative = Boolean.TRUE.equals(sign());
        int body = pos;
        String whole = null, fraction = null;
        Exponent exp = null;
        Boolean single = null;
        boolean cut = false, matched = false;
        String first = numeral(10);
        if (first != null && one('.')) {
            cut = matched = true;
            whole = first;
            fraction = numeral(10);
            exp = exponent();
            single = floatSuffix();
        }
        if (!cut) {
            pos = body;
            if (one('.')) {
                cut = true;
                fraction = numeral(10);
                if (fraction != null) {
                    matched = true;
                    exp = exponent();
                    single = floatSuffix();
                }
            }
        }
        if (!cut) {
            pos = body;
            String next = numeral(10);
            if (next != null) {
                Exponent read = exponent();
                if (read != null) {
                    cut = matched = true;
                    whole = next;
                    exp = read;
                    single = floatSuffix();
                }
            }
        }
        if (!cut) {
            pos = body;
            String next = numeral(10);
            if (next != null) {
                Exponent read = exponent();
                single = floatSuffix();
                if (single != null) {
                    matched = true;
                    whole = next;
                    exp = read;
                }
            }
        }
        if (!matched) {
            pos = start;
            return null;
        }
        var number = new StringBuilder();
        if (negative) number.append('-');
        if (whole != null) number.append(whole.replace("_",""));
        if (fraction != null) number.append('.').append(fraction.replace("_",""));
        if (exp != null) {
            number.append('e');
            if (exp.negative) number.append('-');
            number.append(exp.digits.replace("_",""));
        }
        if (Boolean.TRUE.equals(single)) {
            float value = Float.parseFloat(number.toString());
            if (Float.isFinite(value)) return new FloatTag(value + 0.0f);
        } else {
            double value = Double.parseDouble(number.toString());
            if (Double.isFinite(value)) return new DoubleTag(value + 0.0);
        }
        here("Non-finite numbers are not allowed");
        pos = start;
        return null;
    }

    private String numeral(int radix) {
        int start = pos;
        skipSpace();
        int first = pos;
        while (pos < text.length() && (text.charAt(pos) == '_' || digit(text.charAt(pos),radix) >= 0)) pos++;
        if (first == pos) {
            String kind = radix == 2 ? "binary" : radix == 16 ? "hexadecimal" : "decimal";
            here("Expected " + kind + " numeral");
            pos = start;
            return null;
        }
        if (text.charAt(first) == '_' || text.charAt(pos-1) == '_') {
            store(first,"Underscores are not allowed at the start or end of a numeral");
            pos = start;
            return null;
        }
        return text.substring(first,pos);
    }

    private record IntLiteral(boolean negative,int radix,String digits,Boolean signed,char kind) {}

    private IntLiteral integer() {
        int start = pos;
        boolean negative = Boolean.TRUE.equals(sign());
        int radix = 10;
        String digits = "0";
        if (one('0')) {
            if (either('x','X')) {
                digits = numeral(16);
                if (digits == null) { pos = start; return null; }
                radix = 16;
            } else {
                int afterZero = pos;
                String binary = null;
                if (either('b','B')) {
                    binary = numeral(2);
                    if (binary == null) pos = afterZero;
                }
                if (binary != null) {
                    radix = 2;
                    digits = binary;
                } else if (numeral(10) != null) {
                    here("Leading zeroes are not allowed");
                    pos = start;
                    return null;
                }
            }
        } else {
            digits = numeral(10);
            if (digits == null) { pos = start; return null; }
        }
        int before = pos;
        if (either('u','U')) {
            char unsigned = kind();
            if (unsigned != 0) return new IntLiteral(negative,radix,digits,false,unsigned);
            pos = before;
        }
        if (either('s','S')) {
            char signed = kind();
            if (signed != 0) return new IntLiteral(negative,radix,digits,true,signed);
            pos = before;
        }
        return new IntLiteral(negative,radix,digits,null,kind());
    }

    private char kind() {
        if (either('b','B')) return 'b';
        if (either('s','S')) return 's';
        if (either('i','I')) return 'i';
        if (either('l','L')) return 'l';
        return 0;
    }

    private Tag tag(IntLiteral literal,char kind) {
        boolean signed = literal.signed == null ? literal.radix == 10 : literal.signed;
        if (!signed && literal.negative) {
            here("Expected a non-negative number");
            return null;
        }
        String number = (literal.negative ? "-" : "") + literal.digits.replace("_","");
        int radix = literal.radix;
        try {
            if (signed) return switch (kind) {
                case 'b' -> new ByteTag(Byte.parseByte(number,radix));
                case 's' -> new ShortTag(Short.parseShort(number,radix));
                case 'i' -> new IntTag(Integer.parseInt(number,radix));
                case 'l' -> new LongTag(Long.parseLong(number,radix));
                default -> throw new AssertionError("invalid integer type");
            };
            return switch (kind) {
                case 'b','s' -> {
                    int x = Integer.parseInt(number,radix);
                    if (x >>> (kind == 'b' ? 8 : 16) != 0)
                        throw new NumberFormatException("out of range: " + x);
                    yield kind == 'b' ? new ByteTag((byte)x) : new ShortTag((short)x);
                }
                case 'i' -> new IntTag(Integer.parseUnsignedInt(number,radix));
                case 'l' -> new LongTag(Long.parseUnsignedLong(number,radix));
                default -> throw new AssertionError("invalid unsigned integer type");
            };
        } catch (NumberFormatException outOfRange) {
            here("Failed to parse number '" + outOfRange.getMessage() + "'");
            return null;
        }
    }

    private CompoundTag compound() {
        int start = pos;
        if (!one('{')) return null;
        enter(pos - 1);
        var entries = new HashMap<String,Tag>();
        boolean first = true;
        while (first || one(',')) {
            int after = pos;
            if (!entry(entries)) {
                pos = after;
                break;
            }
            first = false;
        }
        depth--;
        if (one('}')) return new CompoundTag(entries);
        pos = start;
        return null;
    }

    private boolean entry(Map<String,Tag> entries) {
        int start = pos;
        String key = quoted();
        if (key == null) key = unquoted();
        if (key != null && one(':')) {
            Tag value = literal();
            if (value != null) {
                if (!key.isEmpty()) { entries.put(key,value); return true; }
                here("Empty keys are not allowed");
            }
        }
        pos = start;
        return false;
    }

    private Tag list() {
        int start = pos;
        if (!one('[')) return null;
        int inner = pos;
        char prefix = one('B') ? 'b' : one('L') ? 'l' : one('I') ? 'i' : 0;
        if (prefix != 0 && one(';')) {
            var items = new ArrayList<IntLiteral>();
            do {
                IntLiteral number = integer();
                if (number == null) break;
                if (items.size() >= NbtInspection.NODES) throw error("SNBT inspection array budget exceeded", pos);
                items.add(number);
            } while (one(','));
            if (one(']')) {
                Tag packed = array(prefix,items);
                if (packed != null) return packed;
            }
        } else {
            pos = inner;
            enter(inner-1);
            var items = literals();
            depth--;
            if (one(']')) return ChunkSidecarNbt.mixedList(items);
        }
        pos = start;
        return null;
    }

    private ArrayList<Tag> literals() {
        var items = new ArrayList<Tag>();
        do {
            int after = pos;
            Tag value = literal();
            if (value == null) {
                pos = after;
                break;
            }
            items.add(value);
        } while (one(','));
        return items;
    }

    private Tag array(char type,List<IntLiteral> items) {
        var values = new long[items.size()];
        for (int i = 0; i < values.length; i++) {
            IntLiteral literal = items.get(i);
            char element = literal.kind == 0 ? type : literal.kind;
            boolean valid = type == 'b' ? element == 'b' : type == 'l' || element != 'l';
            if (!valid) { here("Invalid array element type"); return null; }
            Tag encoded = tag(literal,element);
            if (encoded == null) return null;
            values[i] = ChunkSidecarNbt.number(encoded).longValue();
        }
        if (type == 'l') return new LongArrayTag(values);
        if (type == 'i') {
            var ints = new int[values.length];
            for (int i = 0; i < ints.length; i++) ints[i] = (int)values[i];
            return new IntArrayTag(ints);
        }
        var bytes = new byte[values.length];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte)values[i];
        return new ByteArrayTag(bytes);
    }

    private String unquoted() {
        int start = pos;
        skipSpace();
        int first = pos;
        while (pos < text.length() && word(text.charAt(pos))) pos++;
        if (pos > first) return text.substring(first,pos);
        here("Expected a valid unquoted string");
        pos = start;
        return null;
    }

    private Tag builtin() {
        int start = pos;
        String name = unquoted();
        if (name == null) return null;
        int after = pos;
        List<Tag> args = null;
        if (one('(')) {
            enter(pos-1);
            args = literals();
            depth--;
            if (!one(')')) pos = after;
        }
        if (numberStart(name.charAt(0))) here("Invalid start of unquoted string");
        else if (args == null) {
            if (name.equalsIgnoreCase("true")) return new ByteTag((byte)1);
            if (name.equalsIgnoreCase("false")) return new ByteTag((byte)0);
            return new StringTag(name);
        } else if (args.size() == 1 && name.equals("bool")) {
            Number number = ChunkSidecarNbt.number(args.getFirst());
            if (number != null) return new ByteTag((byte)(number.doubleValue() == 0.0 ? 0 : 1));
            here("Expected a number or boolean");
        } else if (args.size() == 1 && name.equals("uuid")) {
            if (args.getFirst() instanceof StringTag arg) {
                try {
                    UUID uuid = UUID.fromString(arg.value());
                    long most = uuid.getMostSignificantBits(), least = uuid.getLeastSignificantBits();
                    return new IntArrayTag(new int[]{(int)(most>>>32),(int)most,(int)(least>>>32),(int)least});
                } catch (IllegalArgumentException badUuid) { /* the grammar reports the operation's error below */ }
            }
            here("Expected a UUID string");
        } else here("No such operation: " + name + "/" + args.size());
        pos = start;
        return null;
    }

    private String quoted() {
        int start = pos;
        char mark = one('"') ? '"' : one('\'') ? '\'' : 0;
        if (mark == 0) return null;
        char other = mark == '"' ? '\'' : '"';
        var value = new StringBuilder();
        for (;;) {
            int at = pos;
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == '\\' || c == mark || c == other) break;
                pos++;
            }
            if (pos > at) {
                value.append(text,at,pos);
                continue;
            }
            here("Invalid string contents");
            if (one('\\')) {
                if (escape(value)) continue;
                pos = at;
            }
            if (one(other)) { value.append(other); continue; }
            break;
        }
        if (one(mark)) return value.toString();
        pos = start;
        return null;
    }

    private boolean escape(StringBuilder value) {
        int start = pos;
        String choices = "bstnfr\\'\"", replacements = "\b \t\n\f\r\\'\"";
        for (int i = 0; i < choices.length(); i++) {
            if (one(choices.charAt(i))) {
                value.append(replacements.charAt(i));
                return true;
            }
        }
        for (int i = 0; i < 3; i++) {
            if (!one("xuU".charAt(i))) continue;
            int size = 2 << i;
            long codePoint = 0;
            int j = 0;
            for (; j < size && pos+j < text.length(); j++) {
                int d = digit(text.charAt(pos+j),16);
                if (d < 0) break;
                codePoint = codePoint * 16 + d;
            }
            if (j == size) {
                pos += size;
                if (codePoint <= Character.MAX_CODE_POINT) {
                    value.appendCodePoint((int)codePoint);
                    return true;
                }
                here("Invalid code point U+" + Long.toHexString(codePoint).toUpperCase(java.util.Locale.ROOT));
            } else here("Expected a " + size + " digit hexadecimal escape");
            pos = start;
        }
        if (one('N') && one('{')) {
            int begin = pos;
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (!(c == ' ' || c == '-' || asciiLetter(c) || digit(c,10) >= 0)) break;
                pos++;
            }
            int end = pos;
            if (end > begin && one('}')) {
                try {
                    value.appendCodePoint(Character.codePointOf(text.substring(begin,end)));
                    return true;
                } catch (IllegalArgumentException unknown) { /* stored below */ }
            }
            here("Invalid character name");
        }
        pos = start;
        return false;
    }

    private static boolean numberStart(char c) { return c == '+' || c == '-' || c == '.' || digit(c,10) >= 0; }
    private static boolean word(char c) { return asciiLetter(c) || digit(c,10) >= 0 || "_-+.".indexOf(c) >= 0; }
    private static boolean asciiLetter(char c) { return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z'; }

    private static int digit(char c,int radix) {
        int v = c >= '0' && c <= '9' ? c-'0' : c >= 'a' && c <= 'f' ? c-'a'+10 : c >= 'A' && c <= 'F' ? c-'A'+10 : -1;
        return v < radix ? v : -1;
    }
}
