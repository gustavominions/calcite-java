package calcite.wire;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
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
        Objects.requireNonNull(packet);
        if (packet.length == 0 || packet.length > maxInflatedBytes) {
            throw new ProtocolException("invalid packet length " + packet.length);
        }
        byte[] envelope = encodeEnvelope(packet);
        if (envelope.length > maxFrameBytes) throw new ProtocolException("frame exceeds configured budget");
        out.write(lengthBytes(envelope.length));
        out.write(envelope);
    }

    private byte[] encodeEnvelope(byte[] packet) throws ProtocolException {
        if (threshold == DISABLED) return packet;
        if (packet.length < threshold) {
            byte[] raw = new byte[packet.length + 1]; // VarInt zero then the packet.
            System.arraycopy(packet, 0, raw, 1, packet.length);
            return raw;
        }
        Deflater zlib = new Deflater();
        try {
            zlib.setInput(packet);
            zlib.finish();
            int header = varIntBytes(packet.length);
            // One sentinel byte distinguishes a stream filling its budget exactly from
            // one whose zlib payload itself exceeds it. The caller checks the full
            // envelope length separately once the stream has finished.
            int limit = header + maxFrameBytes + 1;
            byte[] envelope = new byte[Math.min(limit, header + Math.max(64, Math.min(packet.length, 8192)))];
            putLength(envelope, packet.length, header);
            int written = header;
            while (!zlib.finished()) {
                if (written == envelope.length)
                    envelope = Arrays.copyOf(envelope, Math.min(limit, envelope.length * 2));
                int n = zlib.deflate(envelope, written, envelope.length - written);
                if (n == 0 && !zlib.finished()) throw new ProtocolException("zlib compressor stalled");
                written += n;
                if (written - header > maxFrameBytes) throw new ProtocolException("compressed frame exceeds budget");
            }
            return written == envelope.length ? envelope : Arrays.copyOf(envelope, written);
        } finally {
            zlib.end();
        }
    }

    /** Minecraft lengths are positive; the 8 MiB inflated limit can use four bytes. */
    private static int varIntBytes(int length) {
        return (38 - Integer.numberOfLeadingZeros(length | 1)) / 7;
    }

    private static byte[] lengthBytes(int length) {
        byte[] out = new byte[varIntBytes(length)];
        putLength(out, length, out.length);
        return out;
    }

    private static void putLength(byte[] out, int length, int bytes) {
        for (int i = 0; i < bytes - 1; i++, length >>>= 7) out[i] = (byte)(length | 0x80);
        out[bytes - 1] = (byte)length;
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
            // The frame already owns the compressed bytes. Avoid copying its suffix.
            int offset = envelope.position();
            zlib.setInput(frame, offset, frame.length - offset);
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
