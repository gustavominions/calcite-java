package calcite.game;

import calcite.wire.NbtCodec.*;

/** The original entity NBT narrows integers and floors floating-point values. */
public final class EntityNumbers {
    private EntityNumbers() {}

    public static int intOr(Tag tag, int fallback) {
        return switch (tag) {
            case ByteTag n -> n.value();
            case ShortTag n -> n.value();
            case IntTag n -> n.value();
            case LongTag n -> (int) n.value();
            case FloatTag n -> (int) Math.floor(n.value());
            case DoubleTag n -> (int) Math.floor(n.value());
            case null, default -> fallback;
        };
    }

    public static short shortOr(Tag tag, int fallback) {
        return (short) narrow(tag, fallback, Short.MIN_VALUE, Short.MAX_VALUE);
    }

    public static byte byteOr(Tag tag, int fallback) {
        return (byte) narrow(tag, fallback, Byte.MIN_VALUE, Byte.MAX_VALUE);
    }

    private static int narrow(Tag tag, int fallback, int min, int max) {
        if (tag instanceof DoubleTag d) return saturated(d.value(), min, max);
        if (tag instanceof FloatTag f) return saturated(f.value(), min, max);
        return intOr(tag, fallback);
    }

    private static int saturated(double value, int min, int max) {
        return (int) Math.clamp(Math.floor(value), min, max);
    }
}
