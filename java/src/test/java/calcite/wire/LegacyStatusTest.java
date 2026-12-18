package calcite.wire;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

public final class LegacyStatusTest {
    private static final byte[] PRE_1_3 = {(byte) 0xfe};
    private static final byte[] POST_1_3 = {(byte) 0xfe, 1};
    private static final TcpFrameCodec FRAMES = TcpFrameCodec.uncompressed();
    private static final WireServer.Status BASIC = new WireServer.Status(20, 0, "A Minecraft Server");

    public static void main(String[] args) throws Exception {
        List<byte[]> expected;
        // Bytes from the pinned original Calcite's protocol.legacy response, not this encoder.
        try (var in = new BufferedReader(new InputStreamReader(
                LegacyStatusTest.class.getResourceAsStream("/wire/legacy-status-779.hex"), StandardCharsets.US_ASCII))) {
            expected = in.lines().map(HexFormat.of()::parseHex).toList();
        }
        byte[] withHost = pingHost("a");
        var modern = statusRequests(25565, longHost());
        check(modern[0] == (byte) 0xfe && modern[1] == 1, "modern length can share the old prefix");
        check(LegacyStatus.classify(ByteBuffer.wrap(PRE_1_3)).kind() == LegacyStatus.Kind.V0, "single byte first read");
        check(LegacyStatus.classify(ByteBuffer.wrap(POST_1_3)).kind() == LegacyStatus.Kind.V1, "two byte first read");
        var in = ByteBuffer.wrap(withHost).asReadOnlyBuffer();
        var typed = LegacyStatus.classify(in);
        check(typed.equals(new LegacyStatus.Probe(LegacyStatus.Kind.V1, "a")), "1.6 host");
        check(!in.hasArray() && in.position() == 0, "lookahead never consumes protocol bytes");
        check(LegacyStatus.classify(ByteBuffer.wrap(modern)).kind() == LegacyStatus.Kind.MODERN, "modern after lookahead");
        var unicode = new WireServer.Status(20, 2, "é😀");
        check(Arrays.equals(LegacyStatus.response(LegacyStatus.Kind.V0, unicode), expected.get(2)), "unicode v0 wire");
        check(Arrays.equals(LegacyStatus.response(LegacyStatus.Kind.V1, unicode), expected.get(3)), "unicode v1 wire");

        var bind = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        try (var server = new WireServer(bind, () -> BASIC)) {
            server.start();
            legacy(server.boundAddress(), PRE_1_3, expected.get(0));
            legacy(server.boundAddress(), POST_1_3, expected.get(1));
            legacy(server.boundAddress(), withHost, expected.get(1));
            modern(server.boundAddress());
        }
        try (var server = new WireServer(bind, () -> BASIC, 4, 2000, false)) {
            server.start();
            legacy(server.boundAddress(), POST_1_3, new byte[0]);
            modern(server.boundAddress());
        }
        System.out.println("LegacyStatusTest: original legacy replies, both status modes and modern prefix fallback passed");
    }

    private static byte[] pingHost(String host) {
        var data = new PacketWriter().u8(74);
        writeText(data, host);
        data.i32(25565);
        var ping = new PacketWriter().u8(0xfe).u8(1).u8(0xfa);
        writeText(ping, "MC|PingHost");
        return ping.u16(data.size()).raw(data.toByteArray()).toByteArray();
    }

    private static void writeText(PacketWriter out, String text) {
        out.u16(text.length());
        for (int i = 0; i < text.length(); i++) out.u16(text.charAt(i));
    }

    private static String longHost() {
        return "a".repeat(60) + "." + "b".repeat(60) + "." + "c".repeat(60) + "." + "d".repeat(63);
    }

    private static byte[] statusRequests(int port, String host) throws Exception {
        var out = new ByteArrayOutputStream();
        FRAMES.write(out, new MinecraftProtocol.Handshake(MinecraftProtocol.PROTOCOL_VERSION, host, port,
                MinecraftProtocol.Intent.STATUS).encode());
        FRAMES.write(out, new byte[]{0});
        FRAMES.write(out, new byte[]{1, 0, 0, 0, 0, 0, 0, 0, 42});
        return out.toByteArray();
    }

    private static void modern(InetSocketAddress bind) throws Exception {
        try (var socket = connect(bind)) {
            socket.getOutputStream().write(statusRequests(bind.getPort(), longHost()));
            socket.getOutputStream().flush();
            var in = socket.getInputStream();
            var r = new PacketReader(FRAMES.read(in));
            check(r.varInt() == 0 && r.string(32767).equals(BASIC.json()), "modern status");
            r.finish();
            check(Arrays.equals(FRAMES.read(in), new byte[]{1, 0, 0, 0, 0, 0, 0, 0, 42}), "modern pong");
            check(FRAMES.read(in) == null, "modern close");
        }
    }

    private static void legacy(InetSocketAddress bind, byte[] request, byte[] expected) throws Exception {
        try (var socket = connect(bind)) {
            socket.getOutputStream().write(request);
            socket.getOutputStream().flush();
            socket.shutdownOutput();
            check(Arrays.equals(socket.getInputStream().readNBytes(expected.length + 1), expected), "exact raw reply then EOF");
        }
    }

    private static Socket connect(InetSocketAddress bind) throws Exception {
        var socket = new Socket();
        try {
            socket.connect(bind, 3000);
            socket.setSoTimeout(3000);
            return socket;
        } catch (Exception error) {
            socket.close();
            throw error;
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
