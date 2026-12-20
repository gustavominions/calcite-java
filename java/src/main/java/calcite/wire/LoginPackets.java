package calcite.wire;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Login packet fields from the frozen 26.4.1 registry. These codecs do not authenticate anyone. */
public final class LoginPackets {
    public static final int ENCRYPTION = 1;
    public static final int COMPRESSION = 2;
    static final int MAX_QUERY_PAYLOAD = 1_048_576;
    private static final int CUSTOM_QUERY = 4;
    private static final int CUSTOM_QUERY_ANSWER = 2;
    private LoginPackets() {}
    public record Hello(String name, UUID id) {}
    public record Property(String name, String value, String signature) {}
    public record Profile(UUID id, String name, List<Property> properties) {
        public Profile {
            Objects.requireNonNull(id);
            Objects.requireNonNull(name);
            properties = List.copyOf(properties);
            if (properties.size() > 16) throw new IllegalArgumentException("at most 16 profile properties");
        }
    }
    public record Finished(Profile profile, UUID sessionId, int options) {}
    public record CustomQuery(int transactionId, String channel, byte[] payload) {
        public CustomQuery { payload = queryPayload(payload); }
        @Override public byte[] payload() { return payload.clone(); }
    }
    /** The raw payload begins with the optional-data flag, as it does in Calcite. */
    public record CustomQueryAnswer(int transactionId, byte[] payload) {
        public CustomQueryAnswer { payload = queryPayload(payload); }
        @Override public byte[] payload() { return payload.clone(); }
    }

    private static byte[] queryPayload(byte[] payload) {
        if (payload.length > MAX_QUERY_PAYLOAD) throw new IllegalArgumentException("login query payload exceeds limit");
        return payload.clone();
    }
    public record ServerKey(long salt, String serverId, byte[] publicKey, boolean shouldAuthenticate) {
        public ServerKey { publicKey = publicKey.clone(); }
        @Override public byte[] publicKey() { return publicKey.clone(); }
    }
    public record ClientKey(byte[] publicKey, byte[] signature) {
        public ClientKey {
            publicKey = publicKey.clone();
            signature = signature.clone();
            if (signature.length != 32) throw new IllegalArgumentException("integrity signature must be 32 bytes");
        }
        @Override public byte[] publicKey() { return publicKey.clone(); }
        @Override public byte[] signature() { return signature.clone(); }
    }

    private static PacketReader expect(byte[] payload, int id) throws ProtocolException {
        var r = new PacketReader(payload);
        if (r.varInt() != id) throw new ProtocolException("Expected login packet " + id);
        return r;
    }

    public static Hello readHello(byte[] packet) throws ProtocolException {
        return readHello(new PacketReader(packet));
    }

    public static Hello readHello(PacketReader r) throws ProtocolException {
        if (r.varInt() != 0) throw new ProtocolException("Expected login packet 0");
        var h = new Hello(r.string(16), r.uuid());
        r.finish();
        return h;
    }

    public static byte[] writeHello(Hello h) {
        return new PacketWriter().varInt(0).string(h.name(), 16).uuid(h.id()).toByteArray();
    }

    public static byte[] writeDisconnect(String reason) {
        return new PacketWriter().varInt(0).string("{\"text\":" + MinecraftProtocol.jsonQuoted(reason) + "}", 262144)
                .toByteArray();
    }

    /** Login uses JSON components even though Configuration and Play use NBT components. */
    public static byte[] writeTranslatedDisconnect(String key, String... arguments) {
        StringBuilder json = new StringBuilder("{\"translate\":").append(MinecraftProtocol.jsonQuoted(key));
        if (arguments.length != 0) {
            json.append(",\"with\":[");
            for (int i = 0; i < arguments.length; i++) {
                if (i != 0) json.append(',');
                json.append(MinecraftProtocol.jsonQuoted(arguments[i]));
            }
            json.append(']');
        }
        json.append('}');
        return new PacketWriter().varInt(0).string(json.toString(), 262144).toByteArray();
    }

    public static ServerKey readServerKey(byte[] packet) throws ProtocolException {
        var r = expect(packet, 1);
        var value = new ServerKey(r.i64(), r.string(20), r.byteArray(384), r.bool());
        r.finish();
        return value;
    }

    public static byte[] writeServerKey(ServerKey key) {
        return new PacketWriter().varInt(1).i64(key.salt()).string(key.serverId(), 20)
                .byteArray(key.publicKey(), 384).bool(key.shouldAuthenticate()).toByteArray();
    }

    public static ClientKey readClientKey(byte[] packet) throws ProtocolException {
        var r = expect(packet, 1);
        var value = new ClientKey(r.byteArray(384), r.bytes(32));
        r.finish();
        return value;
    }

    public static byte[] writeClientKey(ClientKey key) {
        return new PacketWriter().varInt(1).byteArray(key.publicKey(), 384).raw(key.signature()).toByteArray();
    }

    public static byte[] writeFinished(Finished data) {
        Profile p = data.profile();
        var w = new PacketWriter().varInt(2).uuid(p.id()).string(p.name(), 16).varInt(p.properties().size());
        for (Property property : p.properties()) {
            w.string(property.name(), 64).string(property.value(), 32767).bool(property.signature() != null);
            if (property.signature() != null) w.string(property.signature(), 1024);
        }
        return w.uuid(data.sessionId()).u8(data.options()).toByteArray();
    }

    public static Finished readFinished(byte[] packet) throws ProtocolException {
        var r = expect(packet, 2);
        UUID id = r.uuid();
        String name = r.string(16);
        int n = r.count(16);
        List<Property> properties = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            properties.add(new Property(r.string(64), r.string(32767), r.bool() ? r.string(1024) : null));
        }
        var finished = new Finished(new Profile(id, name, properties), r.uuid(), r.u8());
        r.finish();
        return finished;
    }

    public static byte[] writeCustomQuery(CustomQuery query) throws ProtocolException {
        return new PacketWriter().varInt(CUSTOM_QUERY).varInt(query.transactionId())
                .string(ConfigurationPackets.id(query.channel()), 32767).raw(query.payload()).toByteArray();
    }

    public static CustomQuery readCustomQuery(byte[] packet) throws ProtocolException {
        var r = expect(packet, CUSTOM_QUERY);
        return new CustomQuery(r.varInt(), ConfigurationPackets.id(r.string(32767)), r.rest(MAX_QUERY_PAYLOAD));
    }

    public static byte[] writeCustomQueryAnswer(CustomQueryAnswer answer) {
        return new PacketWriter().varInt(CUSTOM_QUERY_ANSWER).varInt(answer.transactionId())
                .raw(answer.payload()).toByteArray();
    }

    public static CustomQueryAnswer readCustomQueryAnswer(byte[] packet) throws ProtocolException {
        var r = expect(packet, CUSTOM_QUERY_ANSWER);
        return new CustomQueryAnswer(r.varInt(), r.rest(MAX_QUERY_PAYLOAD));
    }

    static byte[] unexpectedQueryResponse() {
        return new PacketWriter().varInt(0)
                .string("{\"translate\":\"multiplayer.disconnect.unexpected_query_response\"}", 262144).toByteArray();
    }

    public static byte[] writeCompression(int threshold) {
        return new PacketWriter().varInt(3).varInt(threshold).toByteArray();
    }

    public static int readCompression(byte[] packet) throws ProtocolException {
        var r = expect(packet, 3);
        int threshold = r.varInt();
        r.finish();
        return threshold;
    }

    public static void readLoginAcknowledged(byte[] packet) throws ProtocolException { expect(packet, 3).finish(); }

    public static byte[] writeLoginAcknowledged() { return new PacketWriter().varInt(3).toByteArray(); }

    public static void readOptionsApplied(byte[] packet) throws ProtocolException { expect(packet, 5).finish(); }

    public static byte[] writeOptionsApplied() { return new PacketWriter().varInt(5).toByteArray(); }

    public static int readApplyOptions(byte[] packet) throws ProtocolException {
        var r = expect(packet, 6);
        int flags = r.u8();
        r.finish();
        return flags;
    }

    public static byte[] writeApplyOptions(int flags) {
        return new PacketWriter().varInt(6).u8(flags).toByteArray();
    }
}
