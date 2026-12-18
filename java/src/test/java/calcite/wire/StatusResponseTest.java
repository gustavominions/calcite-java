package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

public final class StatusResponseTest {
    private static final String ESCAPED = "q\"b\\t\tb\bn\nr\rf\fc" + (char) 1 + (char) 31 + (char) 127
            + "l" + (char) 0x2028 + "p" + (char) 0x2029 + "h<>&='é😀";

    public static void main(String[] args) throws Exception {
        // These responses were emitted by server.status at the pinned Calx commit.
        List<String> expected;
        try (var in = new BufferedReader(new InputStreamReader(
                StatusResponseTest.class.getResourceAsStream("/wire/status-779.jsonl"), StandardCharsets.UTF_8))) {
            expected = in.lines().toList();
        }
        var icon = png(64, 64, 8, 6);
        var samples = new ArrayList<>(List.of(
                new WireServer.PlayerSample(UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210"), "Alex"),
                new WireServer.PlayerSample(new UUID(0, 0), "Anonymous Player")));
        var full = new WireServer.Status(10, 2, "", samples, Optional.of(StatusIcon.fromPng(icon)), true,
                "admin@example.invalid");
        samples.clear();
        Arrays.fill(icon, (byte) 0);
        List<WireServer.Status> cases = List.of(new WireServer.Status(20, 0, "A Minecraft Server"),
                new WireServer.Status(20, 0, ""), new WireServer.Status(20, 0, ESCAPED), full);
        check(expected.size() == cases.size(), "fixture count");
        var state = new AtomicReference<>(cases.getFirst());
        try (var server = new WireServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), state::get)) {
            server.start();
            for (int i = 0; i < expected.size(); i++) {
                state.set(cases.get(i));
                check(state.get().json().equals(expected.get(i)), "native json " + i);
                verifyWire(server.boundAddress(), expected.get(i));
            }
        }
        iconHeaderChecks();
        iconFiles();
        System.out.println("StatusResponseTest: original status JSON and loopback payloads, icon checks passed");
    }

    private static void verifyWire(InetSocketAddress bind, String nativeResponse) throws Exception {
        try (var socket = new Socket()) {
            socket.connect(bind, 3000);
            socket.setSoTimeout(3000);
            var out = socket.getOutputStream();
            var in = socket.getInputStream();
            var frames = TcpFrameCodec.uncompressed();
            frames.write(out, new MinecraftProtocol.Handshake(MinecraftProtocol.PROTOCOL_VERSION, "localhost", bind.getPort(),
                    MinecraftProtocol.Intent.STATUS).encode());
            frames.write(out, new byte[]{0});
            var ping = new PacketWriter().varInt(1).i64(1234).toByteArray();
            frames.write(out, ping);
            out.flush();
            byte[] json = nativeResponse.getBytes(StandardCharsets.UTF_8);
            byte[] expected = new PacketWriter().u8(0).varInt(json.length).raw(json).toByteArray();
            check(Arrays.equals(frames.read(in), expected), "native JSON and length on wire");
            check(Arrays.equals(frames.read(in), ping), "exact pong");
            check(frames.read(in) == null, "closed after pong");
        }
    }

    private static void iconHeaderChecks() throws Exception {
        rejected(new byte[]{(byte) 137, 80}, "EOFException");
        byte[] badSignature = png(64, 64, 8, 6);
        badSignature[1] = 0x70;
        rejected(badSignature, "Bad PNG Signature: 89704E470D0A1A0A");
        byte[] badLength = png(64, 64, 8, 6);
        badLength[11] = 14;
        rejected(badLength, "Bad length for IHDR chunk: 14");
        byte[] badType = png(64, 64, 8, 6);
        badType[12] = 0x69;
        rejected(badType, "Bad type for IHDR chunk: 69484452");
        rejected(png(64, 64, 3, 6), "Invalid bit depth: 3");
        rejected(png(64, 64, 8, 5), "Invalid color type: 5");
        rejected(png(65536, 65536, 16, 6), "Bounds check failed, 65536x65536@16, type: 6");
        rejected(png(64, 32, 8, 6), "Invalid world icon size [64, 32], but expected [64, 64]");
        check(StatusIcon.fromPng(png(64, 64, 8, 6)).equals(StatusIcon.fromPng(png(64, 64, 8, 6))),
                "icon value equality");
    }

    private static void iconFiles() throws Exception {
        var root = Files.createTempDirectory("calcite-status-icons");
        try {
            var primary = root.resolve("server-icon.png");
            var world = root.resolve("icon.png");
            var reports = new ArrayList<String>();
            check(StatusIcon.load(primary, Optional.of(world), reports::add).isEmpty(), "no status icon");

            byte[] local = png(64, 64, 8, 6), fallback = png(64, 64, 1, 0);
            Files.write(world, fallback);
            Files.createDirectory(primary);
            check(StatusIcon.load(primary, Optional.of(world), reports::add).orElseThrow()
                    .equals(StatusIcon.fromPng(fallback)), "fall back when primary is not a file");
            Files.delete(primary);
            Files.write(primary, local);
            check(StatusIcon.load(primary, Optional.of(world), reports::add).orElseThrow()
                    .equals(StatusIcon.fromPng(local)), "primary file takes precedence");
            check(reports.isEmpty(), "no warning for a valid selected file");

            Files.write(primary, new byte[]{0});
            check(StatusIcon.load(primary, Optional.of(world), reports::add).isEmpty(), "invalid primary blocks fallback");
            check(reports.equals(List.of("Couldn't load server icon: EOFException")), "native error");
            reports.clear();

            Files.write(primary, Arrays.copyOf(local, 35_000));
            check(StatusIcon.load(primary, Optional.of(world), reports::add).isEmpty(), "reject oversized status data");
            check(reports.equals(List.of("status icon exceeds string budget")), "bounded response");
        } finally {
            try (var files = Files.walk(root)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static byte[] png(int width, int height, int depth, int color) {
        var header = ByteBuffer.allocate(33);
        header.put(HexFormat.of().parseHex("89504e470d0a1a0a0000000d49484452"));
        return header.putInt(width).putInt(height).put((byte) depth).put((byte) color).array();
    }

    private static void rejected(byte[] png, String reason) throws Exception {
        try {
            StatusIcon.fromPng(png);
            throw new AssertionError("invalid icon accepted: " + reason);
        } catch (ProtocolException e) {
            check(e.getMessage().equals("Couldn't load server icon: " + reason), e.getMessage());
        }
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
