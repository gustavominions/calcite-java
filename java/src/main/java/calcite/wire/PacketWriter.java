package calcite.wire;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Minecraft packet field serialization. */
public final class PacketWriter {
    private final ByteArrayOutputStream out;

    public PacketWriter() { this(64); }
    public PacketWriter(int initialCapacity) { out = new ByteArrayOutputStream(initialCapacity); }

    public PacketWriter u8(int value) {
        if (value < 0 || value > 255) throw new IllegalArgumentException("not a u8");
        out.write(value);
        return this;
    }
    public PacketWriter u16(int value) {
        if (value < 0 || value > 65535) throw new IllegalArgumentException("not a u16");
        out.write(value >>> 8);
        out.write(value);
        return this;
    }
    public PacketWriter i16(short value) { return u16(Short.toUnsignedInt(value)); }
    public PacketWriter i32(int value) {
        for (int shift = 24; shift >= 0; shift -= 8) out.write(value >>> shift);
        return this;
    }
    public PacketWriter i64(long value) {
        for (int shift = 56; shift >= 0; shift -= 8) out.write((int) (value >>> shift));
        return this;
    }
    public PacketWriter f32(float value) { return i32(Float.floatToRawIntBits(value)); }
    public PacketWriter f64(double value) { return i64(Double.doubleToRawLongBits(value)); }
    public PacketWriter bool(boolean value) { return u8(value ? 1 : 0); }

    public PacketWriter varInt(int value) {
        while ((value & ~0x7f) != 0) {
            out.write((value & 0x7f) | 0x80);
            value >>>= 7;
        }
        out.write(value);
        return this;
    }

    public PacketWriter varLong(long value) {
        while ((value & ~0x7fL) != 0) {
            out.write((int) ((value & 0x7f) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
        return this;
    }

    public PacketWriter raw(byte[] bytes) { out.writeBytes(Objects.requireNonNull(bytes)); return this; }

    public PacketWriter byteArray(byte[] bytes, int max) {
        if (bytes.length > max) throw new IllegalArgumentException("Byte array exceeds " + max);
        return varInt(bytes.length).raw(bytes);
    }

    public PacketWriter uuid(UUID value) { return i64(value.getMostSignificantBits()).i64(value.getLeastSignificantBits()); }

    public PacketWriter string(String value, int maxUnits) {
        if (value.length() > maxUnits) {
            throw new IllegalArgumentException("String too big (was " + value.length() + " characters, max " + maxUnits + ")");
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        return varInt(bytes.length).raw(bytes);
    }

    public int size() { return out.size(); }
    public byte[] toByteArray() { return out.toByteArray(); }
}
