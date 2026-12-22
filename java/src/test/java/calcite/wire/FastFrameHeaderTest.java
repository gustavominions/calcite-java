package calcite.wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.DeflaterOutputStream;

public final class FastFrameHeaderTest {
    public static void main(String[] args) throws Exception {
        int cases = 0;
        for (int n : new int[]{1, 2, 126, 127, 128, 129, 255, 256, 16_382, 16_383, 16_384, 16_385}) {
            byte[] packet = sample(n);
            for (int threshold : new int[]{-1, 0, n-1, n, n+1}) {
                verify(packet, threshold);
                cases++;
            }
        }
        int max = TcpFrameCodec.MAX_FRAME_BYTES;
        verify(sample(max), -1);
        verify(sample(max-1), max);
        rejects(new TcpFrameCodec(max+1), sample(max), "frame exceeds configured budget");
        rejects(new TcpFrameCodec(-1, 127, 128), sample(128), "frame exceeds configured budget");
        rejects(new TcpFrameCodec(-1, 128, 127), sample(128), "invalid packet length 128");
        rejects(new TcpFrameCodec(10), new byte[0], "invalid packet length 0");
        byte[] noisy = sample(128);
        var body = compressed(noisy);
        rejects(new TcpFrameCodec(0, body.length - 1, 128), noisy, "frame exceeds configured budget");
        rejects(new TcpFrameCodec(0, 8, 128), noisy, "compressed frame exceeds budget");
        System.out.println("FastFrameHeaderTest: " + (cases + 2) + " reference frames, 6 budget refusals");
    }

    private static byte[] sample(int n) {
        byte[] packet = new byte[n];
        new Random(n).nextBytes(packet);
        return packet;
    }

    private static byte[] compressed(byte[] packet) throws Exception {
        var out = new ByteArrayOutputStream();
        out.writeBytes(new PacketWriter().varInt(packet.length).toByteArray());
        try (var deflate = new DeflaterOutputStream(out)) { deflate.write(packet); }
        return out.toByteArray();
    }

    private static void verify(byte[] packet, int threshold) throws Exception {
        byte[] body = threshold < 0 ? packet : packet.length < threshold
                ? new PacketWriter().varInt(0).raw(packet).toByteArray() : compressed(packet);
        byte[] expected = new PacketWriter().varInt(body.length).raw(body).toByteArray();
        var codec = new TcpFrameCodec(threshold);
        var out = new ByteArrayOutputStream();
        codec.write(out,packet);
        if (!Arrays.equals(expected, codec.frame(packet)) || !Arrays.equals(expected, out.toByteArray()))
            throw new AssertionError("bad wire bytes at " + packet.length + "/" + threshold);
        if (!Arrays.equals(packet, codec.read(new ByteArrayInputStream(expected)))) throw new AssertionError("decode");
    }

    private static void rejects(TcpFrameCodec codec, byte[] packet, String reason) throws Exception {
        var out = new ByteArrayOutputStream();
        for (boolean streaming : new boolean[]{true,false}) {
            try {
                if (streaming) codec.write(out,packet); else codec.frame(packet);
            } catch (ProtocolException e) {
                if (!reason.equals(e.getMessage()) || out.size() != 0) throw new AssertionError(reason, e);
                continue;
            }
            throw new AssertionError("accepted: " + reason);
        }
    }
}
