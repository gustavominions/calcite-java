package calcite.wire;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

public final class MinecraftProtocol {
    private MinecraftProtocol() {}
    public static final String VERSION_NAME = "26.4.1";
    public static final int PROTOCOL_VERSION = 779;
    public static final int DATA_VERSION = 5141;
    public enum State { HANDSHAKE, STATUS, LOGIN, CONFIGURATION, PLAY }
    public enum Intent {
        STATUS(1), LOGIN(2), TRANSFER(3);
        private final int id;
        Intent(int id) { this.id = id; }
        public int id() { return id; }
        static Intent fromId(int id) throws ProtocolException {
            return switch (id) {
                case 1 -> STATUS;
                case 2 -> LOGIN;
                case 3 -> TRANSFER;
                default -> throw new ProtocolException("Unknown connection intent: " + id);
            };
        }
    }

    public record Handshake(int protocolVersion, String hostName, int port, Intent intent) {
        public static Handshake decode(byte[] packet) throws ProtocolException {
            return decode(new PacketReader(packet));
        }
        public static Handshake decode(PacketReader input) throws ProtocolException {
            if (input.varInt() != 0) throw new ProtocolException("Expected handshake packet 0");
            var shape = new Handshake(input.varInt(), input.string(1024), input.u16(), Intent.fromId(input.varInt()));
            input.finish();
            return shape;
        }
        public byte[] encode() {
            return new PacketWriter().varInt(0).varInt(protocolVersion).string(hostName, 1024)
                    .u16(port).varInt(intent.id()).toByteArray();
        }
        public Details details() {
            int i = hostName.indexOf('?');
            if (i < 0) return new Details(hostName, port, Map.of());
            Map<String, String> properties = new LinkedHashMap<>();
            String query = hostName.substring(i + 1);
            if (!query.isEmpty()) {
                try {
                    for (String piece : query.split("&", -1)) {
                        int equals = piece.indexOf('=');
                        String key = equals < 0 ? piece : piece.substring(0, equals);
                        String value = equals < 0 ? "" : piece.substring(equals + 1);
                        properties.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
                    }
                } catch (IllegalArgumentException malformed) {
                    properties.clear();
                }
            }
            return new Details(hostName.substring(0, i), port, Map.copyOf(properties));
        }
    }

    public record Details(String host, int port, Map<String, String> properties) {}

    static String jsonQuoted(String value) {
        StringBuilder s = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') s.append('\\').append(c);
            else if (c < 32 || Character.isSurrogate(c)) {
                s.append("\\u");
                for (int shift = 12; shift >= 0; shift -= 4) s.append(Character.forDigit((c >>> shift) & 15, 16));
            } else s.append(c);
        }
        return s.append('"').toString();
    }
}
