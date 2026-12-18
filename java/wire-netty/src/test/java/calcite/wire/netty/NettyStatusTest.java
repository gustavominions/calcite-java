package calcite.wire.netty;

import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.TcpFrameCodec;
import calcite.wire.WireServer;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ResourceLeakDetector;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;

public final class NettyStatusTest {
    static final InetSocketAddress LOOPBACK = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    static final WireServer.Status STATUS = new WireServer.Status(20, 2, "Netty \"Brasil\"");

    private static final String EXPECTED = "{\"description\":\"Netty \\\"Brasil\\\"\","
            + "\"players\":{\"max\":20,\"online\":2},\"version\":{\"name\":\"26.4.1\",\"protocol\":779}}";

    private NettyStatusTest() {}
    public static void main(String[] args) throws Exception {
        ResourceLeakDetector.setLevel(ResourceLeakDetector.Level.PARANOID);
        verifyOwnershipAndFragmentation();
        try (var server = new NettyStatusServer(LOOPBACK, () -> STATUS, 4, 1000, 2)) {
            server.start();
            exchange(server.boundAddress(), Long.MIN_VALUE, true);
            refuse(server.boundAddress(), MinecraftProtocol.PROTOCOL_VERSION, "playable login is not implemented");
            refuse(server.boundAddress(), 777, "Unsupported Minecraft version");
        }
        verifySlotLimitAndDeadline();
        verifyLegacy();
        System.out.println("NettyStatusTest: ownership release, fragmentation, modern and legacy status, fail-closed login, slots and deadline passed");
    }

    private static void verifyOwnershipAndFragmentation() {
        var channel = new EmbeddedChannel(new NettyStatusServer.VarintFrameDecoder());
        ByteBuf prefix = PooledByteBufAllocator.DEFAULT.directBuffer(1, 1).writeByte(0x82);
        ByteBuf rest = PooledByteBufAllocator.DEFAULT.directBuffer(131, 131).writeByte(1).writeZero(130);
        try {
            check(!channel.writeInbound(prefix), "partial header emitted nothing");
            check(channel.writeInbound(rest), "payload after split header must appear");
            ByteBuf frame = channel.readInbound();
            try {
                check(frame.readableBytes() == 130, "payload size");
            } finally {
                frame.release();
            }
        } finally {
            channel.finishAndReleaseAll();
        }
        check(prefix.refCnt() == 0 && rest.refCnt() == 0, "both inbound references released");
    }

    static void exchange(InetSocketAddress address, long nonce, boolean fragmented) throws Exception {
        var codec = TcpFrameCodec.uncompressed();
        var requests = new ByteArrayOutputStream(64);
        codec.write(requests, new MinecraftProtocol.Handshake(MinecraftProtocol.PROTOCOL_VERSION, "localhost",
                address.getPort(), MinecraftProtocol.Intent.STATUS).encode());
        codec.write(requests, new byte[]{0});
        codec.write(requests, new PacketWriter().varInt(1).i64(nonce).toByteArray());
        byte[] bytes = requests.toByteArray();
        try (Socket client = open(address)) {
            var out = client.getOutputStream();
            if (fragmented) {
                out.write(bytes[0]);
                out.flush();
                out.write(bytes, 1, bytes.length - 1);
            } else out.write(bytes);
            out.flush();
            var in = client.getInputStream();
            var response = new PacketReader(codec.read(in));
            check(response.varInt() == 0 && response.string(32767).equals(EXPECTED), "exact status JSON");
            response.finish();
            var pong = new PacketReader(codec.read(in));
            check(pong.varInt() == 1 && pong.i64() == nonce, "exact ping nonce");
            pong.finish();
            check(codec.read(in) == null, "close after pong");
        }
    }

    private static void verifyLegacy() throws Exception {
        byte[] request = HexFormat.of().parseHex("fe01fa000b004d0043007c00500069006e00670048006f00730074"
                + "00094a00010061000063dd");
        byte[] expected = HexFormat.of().parseHex("ff002500a700310000003100320037000000320036002e0034002e0031"
                + "000000410020004d0069006e006500630072006100660074002000530065007200760065007200000030000000320030");
        var status = new WireServer.Status(20, 0, "A Minecraft Server");
        try (var server = new NettyStatusServer(LOOPBACK, () -> status, 1, 1000, 1)) {
            server.start();
            var address = server.boundAddress();
            try (var socket = open(address)) {
                socket.getOutputStream().write(request);
                socket.getOutputStream().flush();
                check(Arrays.equals(socket.getInputStream().readNBytes(expected.length + 1), expected), "exact native 1.6 response");
            }
            try (var socket = open(address)) {
                var hello = new MinecraftProtocol.Handshake(779, "a".repeat(60) + "." + "b".repeat(60) + "."
                        + "c".repeat(60) + "." + "d".repeat(63), address.getPort(), MinecraftProtocol.Intent.STATUS);
                var modern = new ByteArrayOutputStream();
                var frames = TcpFrameCodec.uncompressed();
                frames.write(modern, hello.encode());
                frames.write(modern, new byte[]{0});
                check(modern.toByteArray()[0] == (byte) 0xfe && modern.toByteArray()[1] == 1, "ambiguous modern prefix");
                socket.getOutputStream().write(modern.toByteArray());
                socket.getOutputStream().flush();
                var packet = new PacketReader(frames.read(socket.getInputStream()));
                check(packet.varInt() == 0 && packet.string(32767).equals(status.json()), "modern bytes forwarded unconsumed");
                packet.finish();
            }
        }
        try (var server = new NettyStatusServer(LOOPBACK, () -> status, 1, 1000, 1, false)) {
            server.start();
            try (var socket = open(server.boundAddress())) {
                socket.getOutputStream().write(new byte[]{(byte) 0xfe, 1});
                socket.getOutputStream().flush();
                check(socket.getInputStream().read() < 0, "legacy disabled");
            }
        }
    }

    private static void verifySlotLimitAndDeadline() throws Exception {
        var codec = TcpFrameCodec.uncompressed();
        try (var server = new NettyStatusServer(LOOPBACK, () -> STATUS, 1, 1000, 1)) {
            server.start();
            var address = server.boundAddress();
            try (Socket first = open(address)) {
                var out = first.getOutputStream();
                codec.write(out, new MinecraftProtocol.Handshake(MinecraftProtocol.PROTOCOL_VERSION, "localhost",
                        address.getPort(), MinecraftProtocol.Intent.STATUS).encode());
                codec.write(out, new byte[]{0});
                out.flush();
                check(codec.read(first.getInputStream()) != null, "first socket reserved the sole slot");
                try (Socket excess = open(address)) {
                    check(excess.getInputStream().read() < 0, "excess connection refused under slot limit");
                }
                check(first.getInputStream().read() < 0, "absolute deadline closes incomplete status connection");
            }
            exchange(address, 7, false);
        }
    }

    private static void refuse(InetSocketAddress address, int version, String reason) throws Exception {
        var codec = TcpFrameCodec.uncompressed();
        try (Socket client = open(address)) {
            var out = client.getOutputStream();
            codec.write(out, new MinecraftProtocol.Handshake(version, "localhost", address.getPort(),
                    MinecraftProtocol.Intent.LOGIN).encode());
            if (version == MinecraftProtocol.PROTOCOL_VERSION) {
                codec.write(out, LoginPackets.writeHello(new LoginPackets.Hello("Player", new UUID(0, 1))));
            }
            out.flush();
            var msg = new PacketReader(codec.read(client.getInputStream()));
            check(msg.varInt() == 0 && msg.string(262144).contains(reason), "correct refusal");
            msg.finish();
        }
    }

    private static Socket open(InetSocketAddress address) throws Exception {
        var client = new Socket();
        try {
            client.setSoTimeout(3000);
            client.setTcpNoDelay(true);
            client.connect(address, 3000);
            return client;
        } catch (Exception e) {
            client.close();
            throw e;
        }
    }

    private static void check(boolean ok, String error) { if (!ok) throw new AssertionError(error); }
}
