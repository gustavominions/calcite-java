package calcite.wire;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** VarInt21 frame envelopes and the independent zlib packet compression layer. */
public final class TcpFrameCodec {
    public static final int MAX_FRAME_BYTES = (1 << 21) - 1;
    public static final int MAX_INFLATED_BYTES = 8 * 1024 * 1024;
    public static final int DISABLED = -1;

    private final int threshold;
    private final int maxFrameBytes;
    private final int maxInflatedBytes;

    public TcpFrameCodec(int threshold) { this(threshold, MAX_FRAME_BYTES, MAX_INFLATED_BYTES); }

    public TcpFrameCodec(int threshold, int maxFrameBytes, int maxInflatedBytes) {
        if (threshold < DISABLED || maxFrameBytes < 1 || maxFrameBytes > MAX_FRAME_BYTES ||
                maxInflatedBytes < 1 || maxInflatedBytes > MAX_INFLATED_BYTES) {
            throw new IllegalArgumentException("invalid compression threshold or packet budget");
        }
        this.threshold = threshold;
        this.maxFrameBytes = maxFrameBytes;
        this.maxInflatedBytes = maxInflatedBytes;
    }

    public static TcpFrameCodec uncompressed() { return new TcpFrameCodec(DISABLED); }

    /** Returns null only for clean EOF between complete frames. */
    public byte[] read(InputStream in) throws IOException {
        Objects.requireNonNull(in);
        int length = 0;
        for (int i = 0; i < 3; i++) {
            int b = in.read();
            if (b < 0) {
                if (i == 0) return null;
                throw new EOFException("incomplete frame length");
            }
            length |= (b & 0x7f) << (7 * i);
            if ((b & 0x80) == 0) {
                if (length <= 0 || length > maxFrameBytes) throw new ProtocolException("invalid frame length " + length);
                // Avoid an inherited readNBytes implementation probing a cipher stream with
                // a zero-byte read: some JDK wrappers pull more input before honoring len=0.
                byte[] frame = new byte[length];
                if (in.readNBytes(frame, 0, length) != length) throw new EOFException("incomplete frame");
                return decodeEnvelope(frame);
            }
        }
        throw new ProtocolException("frame length exceeds three bytes");
    }

    public void write(OutputStream out, byte[] packet) throws IOException {
        Objects.requireNonNull(out);
        byte[] body = wireBody(packet);
        out.write(frameBuffer(body.length, hasZeroPrefix(packet.length), false));
        out.write(body);
    }

    boolean sameFraming(TcpFrameCodec other) {
        return threshold == other.threshold && maxFrameBytes == other.maxFrameBytes
                && maxInflatedBytes == other.maxInflatedBytes;
    }

    byte[] frame(byte[] packet) throws ProtocolException {
        byte[] body = wireBody(packet);
        byte[] frame = frameBuffer(body.length, hasZeroPrefix(packet.length), true);
        System.arraycopy(body, 0, frame, frame.length - body.length, body.length);
        return frame;
    }

    private boolean hasZeroPrefix(int length) {
        return threshold != DISABLED && length < threshold;
    }

    // A three-byte VarInt at most. For ordinary writes the body follows directly from its own array.
    private byte[] frameBuffer(int bodyLength, boolean zeroPrefix, boolean includeBody) throws ProtocolException {
        int length = bodyLength + (zeroPrefix ? 1 : 0);
        if (length > maxFrameBytes) throw new ProtocolException("frame exceeds configured budget");
        int headerSize = length < 128 ? 1 : length < 16384 ? 2 : 3;
        byte[] buffer = new byte[headerSize + (zeroPrefix ? 1 : 0) + (includeBody ? bodyLength : 0)];
        for (int i = 0; i < headerSize - 1; i++) {
            buffer[i] = (byte)(length | 0x80);
            length >>>= 7;
        }
        buffer[headerSize - 1] = (byte)length;
        return buffer;
    }

    private byte[] wireBody(byte[] packet) throws ProtocolException {
        Objects.requireNonNull(packet);
        if (packet.length == 0 || packet.length > maxInflatedBytes) {
            throw new ProtocolException("invalid packet length " + packet.length);
        }
        if (threshold == DISABLED || hasZeroPrefix(packet.length)) return packet;
        Deflater zlib = new Deflater();
        try {
            zlib.setInput(packet);
            zlib.finish();
            var compressed = new ByteArrayOutputStream(Math.min(packet.length, 8192));
            int length = packet.length;
            while (length >= 128) {
                compressed.write(length | 0x80);
                length >>>= 7;
            }
            compressed.write(length);
            int prefix = compressed.size();
            byte[] block = new byte[8192];
            while (!zlib.finished()) {
                int n = zlib.deflate(block);
                if (n == 0 && !zlib.finished()) throw new ProtocolException("zlib compressor stalled");
                if ((long) compressed.size() - prefix + n > maxFrameBytes) throw new ProtocolException("compressed frame exceeds budget");
                compressed.write(block, 0, n);
            }
            return compressed.toByteArray();
        } finally {
            zlib.end();
        }
    }

    private byte[] decodeEnvelope(byte[] frame) throws ProtocolException {
        if (threshold == DISABLED) {
            if (frame.length > maxInflatedBytes) throw new ProtocolException("uncompressed packet exceeds budget");
            return frame;
        }
        PacketReader envelope = new PacketReader(frame);
        int advertised = envelope.count(maxInflatedBytes);
        if (advertised == 0) {
            if (envelope.remaining() == 0) throw new ProtocolException("empty uncompressed packet");
            // Calcite/vanilla do not enforce the threshold for an explicit raw envelope.
            return envelope.rest(maxInflatedBytes);
        }
        if (advertised < threshold) throw new ProtocolException("compressed packet below threshold");
        byte[] decoded = new byte[advertised];
        Inflater zlib = new Inflater();
        try {
            zlib.setInput(envelope.rest(maxFrameBytes));
            int pos = 0;
            while (pos < decoded.length && !zlib.finished()) {
                int n = zlib.inflate(decoded, pos, decoded.length - pos);
                if (n == 0) break;
                pos += n;
            }
            if (pos != advertised) throw new ProtocolException("zlib output size does not match packet length");
            // Consume any remaining checksum even if the destination filled on the last call.
            if (!zlib.finished() && (zlib.inflate(new byte[1]) != 0 || !zlib.finished())) {
                throw new ProtocolException("zlib output exceeds packet length or is incomplete");
            }
            if (zlib.getRemaining() != 0) throw new ProtocolException("trailing bytes after zlib packet");
            return decoded;
        } catch (DataFormatException malformed) {
            throw new ProtocolException("invalid zlib packet", malformed);
        } finally {
            zlib.end();
        }
    }
}
