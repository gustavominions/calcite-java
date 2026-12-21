package calcite.wire;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Packet fields, over a single bounded packet body. */
public final class PacketReader {
    private final ByteBuffer in;

    public PacketReader(byte[] bytes) { this(ByteBuffer.wrap(Objects.requireNonNull(bytes))); }
    public PacketReader(ByteBuffer bytes) {
        in = Objects.requireNonNull(bytes).slice().order(ByteOrder.BIG_ENDIAN);
    }

    public int remaining() { return in.remaining(); }
    public int position() { return in.position(); }

    private void require(int n) throws ProtocolException {
        if (n < 0 || n > remaining()) {
            throw new ProtocolException("Not enough bytes in buffer, expected " + n + ", but got " + remaining());
        }
    }

    public int u8() throws ProtocolException { require(1); return Byte.toUnsignedInt(in.get()); }
    public int u16() throws ProtocolException { require(2); return Short.toUnsignedInt(in.getShort()); }
    public short i16() throws ProtocolException { require(2); return in.getShort(); }
    public int i32() throws ProtocolException { require(4); return in.getInt(); }
    public long i64() throws ProtocolException { require(8); return in.getLong(); }
    public float f32() throws ProtocolException { return Float.intBitsToFloat(i32()); }
    public double f64() throws ProtocolException { return Double.longBitsToDouble(i64()); }
    public boolean bool() throws ProtocolException { return u8() != 0; }

    public int varInt() throws ProtocolException {
        int first = u8();
        if (first < 0x80) return first;
        int value = first & 0x7f;
        for (int i = 1; i < 5; i++) {
            int b = u8();
            value |= (b & 0x7f) << (7 * i);
            if ((b & 0x80) == 0) return value;
        }
        throw new ProtocolException("VarInt too big");
    }

    public long varLong() throws ProtocolException {
        int first = u8();
        if (first < 0x80) return first;
        long value = first & 0x7f;
        for (int i = 1; i < 10; i++) {
            int b = u8();
            value |= (long) (b & 0x7f) << (7 * i);
            if ((b & 0x80) == 0) return value;
        }
        throw new ProtocolException("VarLong too big");
    }

    public UUID uuid() throws ProtocolException { return new UUID(i64(), i64()); }

    public byte[] bytes(int size) throws ProtocolException {
        require(size);
        byte[] value = new byte[size];
        in.get(value);
        return value;
    }

    void readInto(byte[] destination, int offset, int size) throws ProtocolException {
        require(size);
        in.get(destination, offset, size);
    }

    void readInto(int[] destination) throws ProtocolException {
        int size = Math.multiplyExact(destination.length, Integer.BYTES);
        require(size);
        in.asIntBuffer().get(destination);
        in.position(in.position() + size);
    }

    void readInto(long[] destination) throws ProtocolException {
        int size = Math.multiplyExact(destination.length, Long.BYTES);
        require(size);
        in.asLongBuffer().get(destination);
        in.position(in.position() + size);
    }

    void skip(int size) throws ProtocolException {
        require(size);
        in.position(in.position() + size);
    }

    public byte[] byteArray(int max) throws ProtocolException { return bytes(count(max)); }
    public byte[] rest(int max) throws ProtocolException {
        if (max < 0 || remaining() > max) throw new ProtocolException("Remaining bytes exceed limit");
        return bytes(remaining());
    }

    public int count(int max) throws ProtocolException {
        if (max < 0) throw new IllegalArgumentException("negative max");
        int value = varInt();
        if (value < 0 || value > max) throw new ProtocolException("Length " + value + " is outside 0.." + max);
        return value;
    }

    public String string(int maxUnits) throws ProtocolException {
        if (maxUnits < 0) throw new IllegalArgumentException("negative max");
        int n = varInt();
        long maxBytes = maxUnits * 3L;
        if (n > maxBytes) {
            throw new ProtocolException("The received encoded string buffer length is longer than maximum allowed (" + n + " > " + maxBytes + ")");
        }
        if (n < 0) throw new ProtocolException("The received encoded string buffer length is less than zero! Weird string!");
        // Match Netty/vanilla's Java UTF-8 replacement semantics.
        String value = new String(bytes(n), StandardCharsets.UTF_8);
        if (value.length() > maxUnits) {
            throw new ProtocolException("The received string length is longer than maximum allowed (" + value.length() + " > " + maxUnits + ")");
        }
        return value;
    }

    public void finish() throws ProtocolException {
        if (remaining() != 0) throw new ProtocolException("Trailing bytes after packet: " + remaining());
    }
}
