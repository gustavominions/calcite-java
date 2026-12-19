package calcite.world;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Converts the old lenient JSON buffet options to NBT as the level fixer does. */
public final class LegacyBuffetOptions {
    private LegacyBuffetOptions() {}

    public static final class MalformedOptions extends IllegalArgumentException {
        private MalformedOptions(String message) { super(message); }
    }

    public static Tag decode(String text) {
        return decode(text,false);
    }

    static Tag decodeLogical(String text) {
        return decode(text,true);
    }

    private static Tag decode(String text,boolean logical) {
        Object value;
        try { value = logical ? HistoricalLenientText.parseExact(text) : HistoricalLenientText.parse(text); }
        catch (HistoricalLenientText.Failure failed) {
            if (failed.syntax() == null) throw failed;
            throw new MalformedOptions("com.google.gson.JsonSyntaxException: "+failed.syntax());
        }
        return value == null ? null : tag(value);
    }

    private static Tag tag(Object value) {
        if (value == null) throw new MalformedOptions(
                "java.lang.NullPointerException: Cannot invoke \"com.google.gson.JsonElement.getAsJsonPrimitive()\" because \"input\" is null");
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte)(b ? 1 : 0));
        if (value instanceof NumberToken n) return number(n.text());
        if (value instanceof List<?> list) {
            var out = new ArrayList<Tag>();
            for (Object item : list) out.add(tag(item));
            return ChunkSidecarNbt.mixedList(out);
        }
        if (value instanceof Map<?, ?> map) {
            var out = new LinkedHashMap<String, Tag>();
            map.forEach((key, child) -> out.put((String)key, tag(child)));
            return new CompoundTag(out);
        }
        throw new IllegalArgumentException("unknown buffet option value");
    }

    private static Tag number(String digits) {
        try {
            long n = new BigDecimal(digits).longValueExact();
            if (n >= -128 && n <= 127) return new ByteTag((byte)n);
            if (n >= -32768 && n <= 32767) return new ShortTag((short)n);
            if (n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE) return new IntTag((int)n);
            return new LongTag(n);
        } catch (ArithmeticException | NumberFormatException ignored) {
            double n;
            try { n = Double.parseDouble(digits); }
            catch (NumberFormatException malformed) { n = 0; }
            float f = (float)n;
            return (double)f == n ? new FloatTag(f) : new DoubleTag(n);
        }
    }
}
