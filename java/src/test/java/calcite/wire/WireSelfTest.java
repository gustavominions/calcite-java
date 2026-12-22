package calcite.wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class WireSelfTest {
    public static void main(String[] args) throws Exception {
        primitives();
        handshakeHosts();
        frame();
        sharedFrames();
        login();
        crypto();
        configuration();
        nbt();
        tcp();
        System.out.println("WireSelfTest: primitives, frame, login codec, session primitives, configuration codecs, NBT and TCP checks passed");
    }

    private static void handshakeHosts() throws Exception {
        for (String[] v : new String[][]{
                {"play.example.com", "play.example.com"}, {"play.example.com?_id=lobby", "play.example.com"},
                {"node1.example.com?_o=play.example.com%3A25565", "play.example.com"},
                {"node1.example.com.?_id=a&_o=play.example.com%3A25565", "play.example.com"},
                {"host.example?_o=2001%3Adb8%3A%3A1%3A25565", "2001:db8::1"},
                {"node1.example.com?_o=play.example.com", "play.example.com"},
                {"node1.example.com?_o=", "node1.example.com"}, {"node1.example.com?_o=%3A25565", "node1.example.com"},
                {"node1.example.com?_o=a%", "node1.example.com"}}) {
            var h = new MinecraftProtocol.Handshake(779, v[0], 25565, MinecraftProtocol.Intent.LOGIN);
            check(MinecraftProtocol.Handshake.decode(h.encode()).info().details().typedHost().equals(v[1]), v[0]);
        }
        String raw = "node1.example.com?_o=play.example.com%3A25565\0FML3\0\0FORGE\0";
        var h = new MinecraftProtocol.Handshake(779, raw, 25565, MinecraftProtocol.Intent.TRANSFER);
        var bytes = h.encode();
        var copy = MinecraftProtocol.Handshake.decode(bytes);
        var info = copy.info();
        check(info.markers().equals(List.of("FML3","FORGE")) && info.details().host().equals("node1.example.com")
                && info.details().typedHost().equals("play.example.com") && info.details().port() == 25565
                && info.protocolVersion() == 779 && info.intent() == MinecraftProtocol.Intent.TRANSFER, "host and markers");
        check(raw.equals(copy.hostName()) && Arrays.equals(bytes,copy.encode()), "observing must preserve the raw handshake");
    }

    private static void sharedFrames() throws Exception {
        byte[] small = {3, 1, 4}, big = new byte[4096];
        Arrays.fill(big, (byte)42);
        var bodies = List.of(small,big);
        check(SharedPlayPackets.forRecipients(bodies,1) == bodies, "single recipient uses ordinary framing");
        var group = (SharedPlayPackets)SharedPlayPackets.forRecipients(bodies,2);
        var expected = List.of(small.clone(),big.clone());
        small[0] = 5; big[0] = 90; group.get(1)[0] = 65;
        check(group.byteSize() == 4099, "shared group budget is uncompressed body size");
        class Capture extends ByteArrayOutputStream {
            final java.util.ArrayList<byte[]> writes = new java.util.ArrayList<>();
            int flushes;
            @Override public void write(byte[] bytes) { writes.add(bytes); writeBytes(bytes); }
            @Override public void flush() { flushes++; }
        }
        var a = new Capture(); var b = new Capture();
        group.writeTo(new TcpFrameCodec(32),a);
        group.writeTo(new TcpFrameCodec(32),b);
        check(a.writes.size() == 2 && b.writes.size() == 2 && a.flushes == 2 && b.flushes == 2, "one shared frame per packet");
        for (int i = 0; i < 2; i++) check(a.writes.get(i) == b.writes.get(i), "frame not reused");
        for (int threshold : new int[]{32, -1, 0, 8192}) {
            var codec = new TcpFrameCodec(threshold);
            var regular = new Capture(); var shared = new Capture();
            for (byte[] body : expected) codec.write(regular,body);
            group.writeTo(codec,shared);
            check(Arrays.equals(regular.toByteArray(),shared.toByteArray()) && shared.flushes == 2, "wire framing " + threshold);
            var input = new ByteArrayInputStream(shared.toByteArray());
            for (byte[] body : expected) check(Arrays.equals(codec.read(input),body), "decoded body " + threshold);
            check(codec.read(input) == null, "no extra frames");
        }
        try {
            group.writeTo(new TcpFrameCodec(32,32,32),new Capture());
            throw new AssertionError("shared frames ignored a recipient limit");
        } catch (ProtocolException expectedLimit) {
            check(expectedLimit.getMessage().equals("invalid packet length 4096"), "wrong packet budget");
        }
    }

    private static void primitives() throws Exception {
        PacketWriter w = new PacketWriter().varInt(0).varInt(127).varInt(128).varInt(-1).varInt(Integer.MIN_VALUE);
        check(hex(w.toByteArray()).equals("007f8001ffffffff0f8080808008"), "VarInt reference bytes");
        PacketReader r = new PacketReader(w.toByteArray());
        for (int expected : new int[]{0, 127, 128, -1, Integer.MIN_VALUE}) check(r.varInt() == expected, "VarInt round trip");
        r.finish();
        for (long n : new long[]{0, 127, 128, -1, Long.MAX_VALUE, Long.MIN_VALUE}) {
            r = new PacketReader(new PacketWriter().varLong(n).toByteArray());
            check(r.varLong() == n, "VarLong round trip");
            r.finish();
        }
        check(new PacketReader(new PacketWriter().string("\uD83D\uDE42", 2).toByteArray()).string(2).equals("\uD83D\uDE42"), "UTF16 units");
        check(new PacketReader(new byte[]{1, (byte) 0xff}).string(1).equals("\uFFFD"), "lossy vanilla UTF8");
        try {
            new PacketReader(new byte[]{(byte) 0x80}).varInt();
            throw new AssertionError("truncated VarInt was accepted");
        } catch (ProtocolException expected) {}
        var h = new MinecraftProtocol.Handshake(779, "server.local?_id=a+b&sample=x%2Fy", 25565, MinecraftProtocol.Intent.LOGIN);
        var copy = MinecraftProtocol.Handshake.decode(h.encode());
        check(copy.equals(h), "handshake roundtrip");
        check(copy.details().properties().equals(Map.of("_id", "a b", "sample", "x/y")), "connection properties");
        var bad = new MinecraftProtocol.Handshake(779, "server.local?_id=good&x=%zz", 25565, MinecraftProtocol.Intent.LOGIN);
        check(bad.details().properties().isEmpty(), "malformed query must discard properties");
        check(hex(new MinecraftProtocol.Handshake(779, "localhost", 25565, MinecraftProtocol.Intent.STATUS).encode())
                .equals("008b06096c6f63616c686f737463dd01"), "handshake reference bytes");
    }

    private static void frame() throws Exception {
        TcpFrameCodec plain = TcpFrameCodec.uncompressed();
        TcpFrameCodec compress = new TcpFrameCodec(32);
        byte[] sample = new byte[66000];
        Arrays.fill(sample, (byte) 42);
        byte[] small = new byte[]{1, 2, 3};
        roundFrame(plain, sample);
        roundFrame(compress, small);
        roundFrame(compress, sample);
        roundFrame(new TcpFrameCodec(0), small);
        var stream = new ByteArrayOutputStream();
        compress.write(stream, small);
        compress.write(stream, sample);
        var in = new ByteArrayInputStream(stream.toByteArray());
        check(Arrays.equals(small, compress.read(in)) && Arrays.equals(sample, compress.read(in))
                && compress.read(in) == null, "two frames and clean EOF");
        try {
            plain.read(new ByteArrayInputStream(new byte[]{3, 1}));
            throw new AssertionError("truncated frame was accepted");
        } catch (EOFException expected) {}
    }

    private static void roundFrame(TcpFrameCodec c, byte[] packet) throws Exception {
        var out = new ByteArrayOutputStream();
        c.write(out, packet);
        byte[] reproduced = c.read(new ByteArrayInputStream(out.toByteArray()));
        check(Arrays.equals(packet, reproduced), "frame round trip");
    }

    private static void login() throws Exception {
        UUID id = UUID.fromString("b49ad905-1dc4-4af4-9c22-6a184c366a65");
        var hello = new LoginPackets.Hello("CalcitePlayer", id);
        check(hello.equals(LoginPackets.readHello(LoginPackets.writeHello(hello))), "login hello");
        var profile = new LoginPackets.Profile(id, "CalcitePlayer", List.of(
                new LoginPackets.Property("texture", "data", "sig"),
                new LoginPackets.Property("option", "other", null)));
        var finished = new LoginPackets.Finished(profile, new UUID(0x123L, 0x456L), 2);
        check(finished.equals(LoginPackets.readFinished(LoginPackets.writeFinished(finished))), "login finished");
        check(LoginPackets.readCompression(LoginPackets.writeCompression(256)) == 256, "set compression");
        var key = new LoginPackets.ServerKey(11, "server", new byte[]{1, 2, 3}, true);
        var parsed = LoginPackets.readServerKey(LoginPackets.writeServerKey(key));
        check(parsed.salt() == 11 && parsed.shouldAuthenticate() && Arrays.equals(parsed.publicKey(), key.publicKey()), "server key codec");
    }

    private static void crypto() throws Exception {
        byte[] prefix = HexFormat.of().parseHex("302a300506032b656e032100");
        byte[] a = Arrays.copyOf(prefix, 44), b = Arrays.copyOf(prefix, 44), shared = new byte[32];
        for (int i = 0; i < 32; i++) {
            a[12 + i] = (byte) i;
            b[12 + i] = (byte) (32 + i);
            shared[i] = (byte) (64 + i);
        }
        var fixture = SessionCrypto.fromShared(779, 0x0102030405060708L, true, "server", a, "Player", b, shared);
        check(hex(fixture.integrityDigest()).equals("ba0f1930701c66643cf8ae780284f8a84380971870b24a4d29ac8fdc53f7be42"), "HMAC reference vector");
        check(fixture.authenticationDigest().equals("85GGL7UUB3AM2QF6EQ6UKS9A5H3D9F92HC0R7BID"), "Base32hex reference vector");
        check(SessionCrypto.hasJoinedUri("Player", fixture.authenticationDigest(), null).getHost()
                .equals("sessionserver.mojang.com"), "fixed auth endpoint");

        var server = SessionCrypto.generateKey();
        var client = SessionCrypto.generateKey();
        var aKeys = SessionCrypto.derive(779, 4L, true, true, server, "server", client.getPublic().getEncoded(), "Player");
        var bKeys = SessionCrypto.derive(779, 4L, true, false, client, "Player", server.getPublic().getEncoded(), "server");
        check(aKeys.verifyIntegrity(bKeys.integrityDigest()), "X25519 transcript");
        byte[] original = new byte[]{0x12, 0x34, 0x56};
        for (boolean serverToClient : new boolean[]{false, true}) {
            check(Arrays.equals(original, bKeys.cipher(serverToClient, false)
                    .doFinal(aKeys.cipher(serverToClient, true).doFinal(original))), "encrypted stream direction");
        }
    }

    private static void configuration() throws Exception {
        var known = List.of(new ConfigurationPackets.KnownPack("minecraft", "core", "26.4.1"));
        for (var direction : PacketRegistry.Direction.values()) {
            check(ConfigurationPackets.readKnownPacks(direction, ConfigurationPackets.writeKnownPacks(direction, known))
                    .equals(known), "known packs round trip");
        }
        var tags = new NbtCodec.CompoundTag(Map.of("test", new NbtCodec.StringTag("example")));
        var registry = new ConfigurationPackets.RegistryData("minecraft:worldgen/biome", List.of(
                new ConfigurationPackets.RegistryEntry("minecraft:plains", tags),
                new ConfigurationPackets.RegistryEntry("minecraft:ocean", null)));
        check(ConfigurationPackets.readRegistry(ConfigurationPackets.writeRegistry(registry)).equals(registry), "registry NBT round trip");
        check(ConfigurationPackets.readEnabledFeatures(ConfigurationPackets.writeEnabledFeatures(List.of("vanilla")))
                .equals(List.of("minecraft:vanilla")), "features round trip");
        var id = PacketRegistry.id(MinecraftProtocol.State.CONFIGURATION, PacketRegistry.Direction.SERVERBOUND, "minecraft:finish_configuration");
        ConfigurationPackets.readAcceptedFinish(new PacketWriter().varInt(id).toByteArray());
        check(PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, "system_chat") >= 0, "play registry anchor");
    }

    private static void nbt() throws Exception {
        var fields = new LinkedHashMap<String, NbtCodec.Tag>();
        fields.put("null\0", new NbtCodec.StringTag("emoji\uD83D\uDE42"));
        fields.put("byte", new NbtCodec.ByteTag((byte) -27));
        fields.put("short", new NbtCodec.ShortTag((short) -510));
        fields.put("int", new NbtCodec.IntTag(19));
        fields.put("long", new NbtCodec.LongTag(Long.MIN_VALUE));
        fields.put("f", new NbtCodec.FloatTag(-5.25f));
        fields.put("d", new NbtCodec.DoubleTag(0.125));
        fields.put("bytes", new NbtCodec.ByteArrayTag(new byte[]{0, 1, -1}));
        fields.put("list", new NbtCodec.ListTag(3, List.of(new NbtCodec.IntTag(7), new NbtCodec.IntTag(8))));
        fields.put("ints", new NbtCodec.IntArrayTag(new int[]{0, 5, -1}));
        fields.put("longs", new NbtCodec.LongArrayTag(new long[]{Long.MIN_VALUE, 9}));
        fields.put("nested", new NbtCodec.CompoundTag(Map.of("b", new NbtCodec.ByteTag((byte) 1))));
        var compound = new NbtCodec.CompoundTag(fields);
        check(NbtCodec.readNetwork(NbtCodec.writeNetwork(compound)).equals(compound), "NBT network roundtrip");
        var named = new NbtCodec.Named("io", compound);
        check(NbtCodec.readNamed(NbtCodec.writeNamed(named), NbtCodec.DEFAULT_LIMITS).equals(named), "NBT named");
        check(hex(NbtCodec.writeNetwork(new NbtCodec.StringTag("\0"))).equals("080002c080"), "NBT modified UTF byte encoding");
        try {
            NbtCodec.readNetwork(new PacketReader(NbtCodec.writeNetwork(compound)), new NbtCodec.Limits(1, 1000, 10000, 1000));
            throw new AssertionError("NBT depth limit did not apply");
        } catch (ProtocolException expected) {}
    }

    private static void tcp() throws Exception {
        var statusServer = new WireServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                () -> new WireServer.Status(14, 3, "Teste \"Java\""), 10, 1500);
        try (statusServer) {
            statusServer.start();
            TcpFrameCodec frames = TcpFrameCodec.uncompressed();
            try (Socket socket = new Socket()) {
                socket.connect(statusServer.boundAddress(), 1500);
                socket.setSoTimeout(1500);
                var out = socket.getOutputStream();
                var in = socket.getInputStream();
                frames.write(out, new MinecraftProtocol.Handshake(779, "localhost", statusServer.boundAddress().getPort(),
                        MinecraftProtocol.Intent.STATUS).encode());
                frames.write(out, new byte[]{0});
                long time = -9223372036854775807L;
                frames.write(out, new PacketWriter().varInt(1).i64(time).toByteArray());
                out.flush();
                var status = new PacketReader(frames.read(in));
                check(status.varInt() == 0, "status response id");
                String json = status.string(32767);
                check(json.contains("\"protocol\":779") && json.contains("26.4.1") && json.contains("Teste \\\"Java\\\""), "status JSON");
                status.finish();
                var pong = new PacketReader(frames.read(in));
                check(pong.varInt() == 1 && pong.i64() == time, "ping nonce");
                pong.finish();
                check(frames.read(in) == null, "pong closes connection");
            }
            try (Socket socket = new Socket()) {
                socket.connect(statusServer.boundAddress(), 1500);
                socket.setSoTimeout(1500);
                var out = socket.getOutputStream();
                var in = socket.getInputStream();
                frames.write(out, new MinecraftProtocol.Handshake(779, "localhost", statusServer.boundAddress().getPort(),
                        MinecraftProtocol.Intent.LOGIN).encode());
                frames.write(out, LoginPackets.writeHello(new LoginPackets.Hello("CalcitePlayer", new UUID(0, 0))));
                out.flush();
                var disconnect = new PacketReader(frames.read(in));
                check(disconnect.varInt() == 0 && disconnect.string(262144).contains("playable login is not implemented"),
                        "development login fails closed");
                disconnect.finish();
                check(frames.read(in) == null, "login refusal closes connection");
            }
        }
        check(statusServer.listenerFailure() == null, "listener did not fail");
    }

    private static String hex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
