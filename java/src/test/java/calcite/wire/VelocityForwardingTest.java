package calcite.wire;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

public final class VelocityForwardingTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final String SECRET = "fixture-shared-secret";
    private static final UUID CLAIMED = new UUID(0, 1);
    private static final UUID SESSION = new UUID(0, 2);
    private static final LoginPackets.Profile FORWARDED = new LoginPackets.Profile(
            UUID.fromString("12345678-abcd-4321-9876-fedcba987654"), "Forwarded",
            List.of(new LoginPackets.Property("textures", "fixture", "signature"),
                    new LoginPackets.Property("skin", "sample", null)));
    // Fixed independently generated HMAC, using Python's hmac.digest.
    private static final byte[] SIGNED = HEX.parseHex(
            "012426e30f563ecf64b7840aaf50339b5f098aaaa1f1ba3926122696e624fde4b6" +
            "040a3139322e302e322e313012345678abcd43219876fedcba98765409466f7277617264656402" +
            "087465787475726573076669787475726501097369676e617475726504736b696e0673616d706c6500");
    private static final String IPV4 = "192.0.2.10";

    public static void main(String[] args) throws Exception {
        queryCodecs();
        decodeData();
        completes(TcpFrameCodec.DISABLED, false);
        completes(8, true);
        refused(new byte[]{0}, false, "only lets players in through");
        refused(SIGNED, true, "multiplayer.disconnect.unexpected_query_response");
        var changed = SIGNED.clone();
        changed[changed.length - 1] ^= 1;
        refused(changed, false, "couldn't verify the player data");
        System.out.println("VelocityForwardingTest: wire bytes, signed profiles, deferred compression and refusals passed");
    }

    private static void queryCodecs() throws Exception {
        var forwarding = new VelocityForwarding(SECRET);
        byte[] query = forwarding.request(0x1234);
        check(HEX.formatHex(query).equals("04b4241476656c6f636974793a706c617965725f696e666f04"), "query bytes");
        var parsed = LoginPackets.readCustomQuery(query);
        check(parsed.transactionId() == 0x1234 && parsed.channel().equals(VelocityForwarding.CHANNEL)
                && Arrays.equals(parsed.payload(), new byte[]{4}), "query fields");

        byte[] ack = LoginPackets.writeCustomQueryAnswer(new LoginPackets.CustomQueryAnswer(-1, new byte[]{0}));
        check(HEX.formatHex(ack).equals("02ffffffff0f00"), "answer includes the presence flag");
        var answer = LoginPackets.readCustomQueryAnswer(ack);
        answer.payload()[0] = 1;
        check(answer.transactionId() == -1 && answer.payload()[0] == 0, "answer retains the immutable raw flag");

        byte[] over = new byte[LoginPackets.MAX_QUERY_PAYLOAD + 2 + 1];
        over[0] = 2;
        throwsProtocol(() -> LoginPackets.readCustomQueryAnswer(over), "limit");
        try {
            new VelocityForwarding("");
            throw new AssertionError("an operator must supply a forwarding secret");
        } catch (IllegalArgumentException expected) { }
    }

    private static void decodeData() throws Exception {
        var v = new VelocityForwarding(SECRET);
        var data = v.read(SIGNED);
        check(data.profile().equals(FORWARDED), "signed properties and identity");
        check(data.address().ip().getHostAddress().equals(IPV4) && data.address().scope() == 0, "numeric IPv4");
        for (int old : List.of(1, 2, 3)) {
            byte[] staged = profileBody(old, "fe80::FFFF:192.0.2.10%4294967295").raw(new byte[]{1, 2, 3}).toByteArray();
            var forwarded = v.read(sign(staged));
            check(forwarded.profile().equals(FORWARDED), "ignore old chat suffix");
            check(forwarded.address().scope() == 0xffff_ffffL
                    && HEX.formatHex(forwarded.address().ip().getAddress()).equals("fe800000000000000000ffffc000020a"),
                    "IPv6 numeric scope, compressed groups, IPv4 tail");
        }
        check(HEX.formatHex(VelocityForwarding.parseAddress("1:2:3:4:a:b:C:D").ip().getAddress())
                .equals("0001000200030004000a000b000c000d"), "eight groups");
        check(HEX.formatHex(VelocityForwarding.parseAddress("::").ip().getAddress()).equals("00".repeat(16)), "all zeros");
        throwsProtocol(() -> v.read(new byte[0]), "only lets players");
        throwsProtocol(() -> v.read(new byte[]{1}), "couldn't verify");
        throwsProtocol(() -> new VelocityForwarding("different secret").read(SIGNED), "couldn't verify");
        throwsProtocol(() -> v.read(sign(new byte[]{5})), "Velocity sent version 5");
        throwsProtocol(() -> v.read(sign(new byte[]{0})), "couldn't read");
        throwsProtocol(() -> v.read(sign(new byte[]{(byte) 0x80})), "couldn't read");
        for (String bad : List.of("localhost", "256.0.2.1", "1.1.1", "0011.1.1.1", "1::2::3", ":1:2:3:4:5:6:7",
                "::ffff:192.0.2.256", "fe80::1%eth0", "fe80::1%4294967296", "12345::")) {
            throwsProtocol(() -> v.read(sign(profileBody(4, bad).toByteArray())), "couldn't read");
        }
        byte[] overProperties = new PacketWriter().varInt(4).string(IPV4, 32767)
                .uuid(FORWARDED.id()).string(FORWARDED.name(), 16).varInt(17).toByteArray();
        throwsProtocol(() -> v.read(sign(overProperties)), "couldn't read");
    }

    private static PacketWriter profileBody(int version, String host) {
        return new PacketWriter().varInt(version).string(host, 32767).uuid(FORWARDED.id())
                .string(FORWARDED.name(), 16).varInt(2).string("textures", 64).string("fixture", 32767)
                .bool(true).string("signature", 1024).string("skin", 64).string("sample", 32767).bool(false);
    }

    private static byte[] sign(byte[] data) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return new PacketWriter().bool(true).raw(mac.doFinal(data)).raw(data).toByteArray();
    }

    private static LoginConfigurationSession flow(int threshold) throws Exception {
        return LoginConfigurationSession.forVelocity(SECRET, new LoginConfigurationSession.Configuration(
                "calcite", List.of("minecraft:vanilla"), List.of(), List.of(), List.of()), SESSION, threshold);
    }

    private static void completes(int threshold, boolean withLegacyPayload) throws Exception {
        try (Fixture f = new Fixture(flow(threshold))) {
            var received = f.begin();
            byte[] payload = SIGNED;
            if (withLegacyPayload) {
                // The custom query has its own 1 MiB cap. A signed older-version tail
                // is measured by that cap, not by the smaller ordinary login frame cap.
                payload = sign(profileBody(1, IPV4).raw(new byte[140_000]).toByteArray());
            }
            f.send(LoginPackets.writeCustomQueryAnswer(new LoginPackets.CustomQueryAnswer(received.transactionId(), payload)));
            if (threshold >= 0) check(LoginPackets.readCompression(f.read()) == threshold, "compression not applied yet");
            var login = LoginPackets.readFinished(f.read());
            check(login.profile().equals(FORWARDED) && !login.profile().id().equals(CLAIMED), "only forwarded profile is used");
            check(login.sessionId().equals(SESSION) && login.options() == (threshold < 0 ? 0 : LoginPackets.COMPRESSION),
                    "session and compression option; no direct encryption");
            f.send(LoginPackets.writeLoginAcknowledged());
            if (threshold >= 0) f.frames = new TcpFrameCodec(threshold);
            check(Arrays.equals(f.read(), ConfigurationPackets.writeBrand(CLIENTBOUND, "calcite")), "config brand after ack");
            check(ConfigurationPackets.readEnabledFeatures(f.read()).equals(List.of("minecraft:vanilla")), "feature flags");
            check(ConfigurationPackets.readKnownPacks(CLIENTBOUND, f.read()).isEmpty(), "pack offer");
            f.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND, List.of()));
            check(ConfigurationPackets.readTags(f.read()).isEmpty(), "tags");
            check(Arrays.equals(f.read(), ConfigurationPackets.finish()), "finish");
            f.send(ConfigurationPackets.acceptedFinish());
            var result = f.result.get(4, TimeUnit.SECONDS);
            check(result.profile().equals(FORWARDED) && result.acceptedAllKnownPacks()
                    && result.forwardedAddress().orElseThrow().ip().getHostAddress().equals(IPV4), "preserve signed origin");
            check(f.read() == null, "no world or Play listener was started");
        }
    }

    private static void refused(byte[] payload, boolean wrongTransaction, String reason) throws Exception {
        try (Fixture f = new Fixture(flow(8))) {
            var received = f.begin();
            int transaction = received.transactionId() + (wrongTransaction ? 1 : 0);
            f.send(LoginPackets.writeCustomQueryAnswer(new LoginPackets.CustomQueryAnswer(transaction, payload)));
            var r = new PacketReader(f.read());
            check(r.varInt() == 0 && r.string(262144).contains(reason), "disconnect reason");
            r.finish();
            try {
                f.result.get(4, TimeUnit.SECONDS);
                throw new AssertionError("failed forwarding allowed configure");
            } catch (ExecutionException rejected) {
                check(rejected.getCause() instanceof ProtocolException, "contract refusal");
            }
            check(f.read() == null, "never continue into configuration after refusal");
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        private final Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        private final FutureTask<LoginConfigurationSession.Result> result;
        private TcpFrameCodec frames = TcpFrameCodec.uncompressed();
        private Fixture(LoginConfigurationSession flow) throws Exception {
            client.setSoTimeout(4000);
            result = new FutureTask<>(() -> {
                try (Socket socket = listener.accept()) {
                    socket.setSoTimeout(4000);
                    return flow.run(socket.getInputStream(), socket.getOutputStream(), socket.getInetAddress());
                }
            });
            Thread.ofVirtual().start(result);
        }
        private LoginPackets.CustomQuery begin() throws Exception {
            send(LoginPackets.writeHello(new LoginPackets.Hello("Claimed", CLAIMED)));
            var q = LoginPackets.readCustomQuery(read());
            check(q.channel().equals(VelocityForwarding.CHANNEL) && Arrays.equals(q.payload(), new byte[]{4}), "ask proxy first");
            return q;
        }
        private void send(byte[] body) throws Exception {
            frames.write(client.getOutputStream(), body);
            client.getOutputStream().flush();
        }
        private byte[] read() throws Exception { return frames.read(client.getInputStream()); }
        @Override public void close() throws Exception {
            try { client.close(); } finally { listener.close(); }
        }
    }

    @FunctionalInterface private interface Attempt { void run() throws Exception; }
    private static void throwsProtocol(Attempt attempt, String reason) throws Exception {
        try {
            attempt.run();
            throw new AssertionError("expected a refusal: " + reason);
        } catch (ProtocolException exception) {
            check(exception.getMessage().contains(reason), "unexpected refusal: " + exception.getMessage());
        }
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
