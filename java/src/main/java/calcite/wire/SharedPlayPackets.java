package calcite.wire;

import java.io.IOException;
import java.io.OutputStream;
import java.util.AbstractList;
import java.util.List;

/** One broadcast's packet bodies and pre-encryption wire frames, never connection state. */
public final class SharedPlayPackets extends AbstractList<byte[]> {
    private final byte[][] bodies, frames;
    private final long byteSize;
    private TcpFrameCodec firstCodec;

    private SharedPlayPackets(List<byte[]> packets) {
        bodies = new byte[packets.size()][];
        frames = new byte[bodies.length][];
        long bytes = 0;
        for (int i = 0; i < bodies.length; i++) {
            bodies[i] = packets.get(i).clone();
            bytes += bodies[i].length;
        }
        byteSize = bytes;
    }

    public static List<byte[]> forRecipients(List<byte[]> bodies, int recipients) {
        return recipients < 2 || bodies.isEmpty() || bodies instanceof SharedPlayPackets
                ? bodies : new SharedPlayPackets(bodies);
    }

    /** Keep a broadcast group intact after one recipient's block view has replaced some bodies. */
    public SharedPlayPackets projected(List<byte[]> result){return new SharedPlayPackets(result);}

    @Override public int size() { return bodies.length; }
    @Override public byte[] get(int index) { return bodies[index].clone(); }
    public long byteSize() { return byteSize; }

    private synchronized byte[] frame(int index, TcpFrameCodec codec) throws ProtocolException {
        if (firstCodec == null) firstCodec = codec;
        if (!firstCodec.sameFraming(codec)) return null;
        if (frames[index] == null) frames[index] = codec.frame(bodies[index]);
        return frames[index];
    }

    void writeTo(TcpFrameCodec codec, OutputStream stream) throws IOException {
        for (int i = 0; i < bodies.length; i++) {
            byte[] bytes = frame(i, codec);
            if (bytes == null) codec.write(stream, bodies[i]);
            else stream.write(bytes);
            stream.flush();
        }
    }
}
