package calcite.wire;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;

/** Velocity modern forwarding, from auth/velocity.calx. */
public final class VelocityForwarding {
    public static final String CHANNEL = "velocity:player_info";
    public static final int VERSION = 4;
    private static final int SIGNED_OFFSET = 33;
    private final SecretKeySpec secret;

    VelocityForwarding(String secret) {
        if (secret.isEmpty()) throw new IllegalArgumentException("velocity forwarding requires a secret");
        this.secret = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** An address literal only; IPv6's unsigned scope is kept separately. */
    public record Address(InetAddress ip, long scope) {
        public Address { Objects.requireNonNull(ip); }
    }

    record Forwarded(Address address, LoginPackets.Profile profile) {}

    byte[] request(int transactionId) throws ProtocolException {
        return LoginPackets.writeCustomQuery(new LoginPackets.CustomQuery(transactionId, CHANNEL, new byte[]{VERSION}));
    }

    Forwarded read(byte[] payload) throws ProtocolException {
        if (payload.length == 0 || payload[0] == 0) {
            throw new ProtocolException("This server only lets players in through its Velocity proxy");
        }
        if (payload.length < SIGNED_OFFSET || !signatureMatches(payload)) {
            throw new ProtocolException("The server couldn't verify the player data Velocity sent: its velocity-secret isn't Velocity's forwarding secret");
        }

        var r = new PacketReader(Arrays.copyOfRange(payload, SIGNED_OFFSET, payload.length));
        int version;
        try {
            version = r.varInt();
        } catch (ProtocolException unreadable) {
            throw malformed(unreadable);
        }
        if (version > VERSION) {
            throw new ProtocolException("Velocity sent version " + version + " of its player data, and the server reads up to " + VERSION);
        }
        if (version < 1) throw malformed(null);

        try {
            var address = parseAddress(r.string(32767));
            var id = r.uuid();
            var name = r.string(16);
            int count = r.count(16);
            var properties = new ArrayList<LoginPackets.Property>(count);
            for (int i = 0; i < count; i++) {
                properties.add(new LoginPackets.Property(r.string(64), r.string(32767), r.bool() ? r.string(1024) : null));
            }
            // Older forwarding versions append a chat key; Calcite does not consume it.
            return new Forwarded(address, new LoginPackets.Profile(id, name, properties));
        } catch (ProtocolException | IllegalArgumentException invalid) {
            throw malformed(invalid);
        }
    }

    private boolean signatureMatches(byte[] payload) throws ProtocolException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(secret);
            mac.update(payload, SIGNED_OFFSET, payload.length - SIGNED_OFFSET);
            return MessageDigest.isEqual(mac.doFinal(), Arrays.copyOfRange(payload, 1, SIGNED_OFFSET));
        } catch (GeneralSecurityException unavailable) {
            throw new ProtocolException("Velocity signature verification is unavailable", unavailable);
        }
    }

    private static ProtocolException malformed(Exception cause) {
        return new ProtocolException("The server couldn't read the player data Velocity sent", cause);
    }

    static Address parseAddress(String literal) {
        try {
            if (literal.indexOf(':') < 0) return new Address(InetAddress.getByAddress(ipv4(literal)), 0);

            int percent = literal.indexOf('%');
            long scope = percent < 0 ? 0 : scope(literal.substring(percent + 1));
            String host = percent < 0 ? literal : literal.substring(0, percent);
            int gap = host.indexOf("::");
            int[] before = gap < 0 ? new int[0] : groups(host.substring(0, gap));
            String rest = gap < 0 ? host : host.substring(gap + 2);
            int lastColon = rest.lastIndexOf(':');
            String last = rest.substring(lastColon + 1);
            int[] after;
            if (last.indexOf('.') >= 0) {
                byte[] v4 = ipv4(last);
                int[] front = groups(lastColon < 0 ? "" : rest.substring(0, lastColon));
                after = Arrays.copyOf(front, front.length + 2);
                after[front.length] = Byte.toUnsignedInt(v4[0]) << 8 | Byte.toUnsignedInt(v4[1]);
                after[front.length + 1] = Byte.toUnsignedInt(v4[2]) << 8 | Byte.toUnsignedInt(v4[3]);
            } else {
                after = groups(rest);
            }
            int n = before.length + after.length;
            if (gap < 0 ? n != 8 : n >= 8) throw new IllegalArgumentException("invalid IPv6 groups");
            byte[] bytes = new byte[16];
            storeGroups(bytes, 0, before);
            storeGroups(bytes, 8 - after.length, after);
            return new Address(Inet6Address.getByAddress(null, bytes, -1), scope);
        } catch (UnknownHostException impossibleWidth) {
            throw new IllegalArgumentException(impossibleWidth);
        }
    }

    private static long scope(String text) {
        long out = 0;
        if (text.isEmpty()) throw new IllegalArgumentException("empty IPv6 scope");
        for (int i = 0; i < text.length(); i++) {
            int c = text.charAt(i);
            if (c < '0' || c > '9') throw new IllegalArgumentException("invalid IPv6 scope");
            out = out * 10 + c - '0';
            if (out > 0xffff_ffffL) throw new IllegalArgumentException("IPv6 scope exceeds unsigned int");
        }
        return out;
    }

    private static int[] groups(String text) {
        if (text.isEmpty()) return new int[0];
        String[] parts = text.split(":", -1);
        if (parts.length > 8) throw new IllegalArgumentException("invalid IPv6 groups");
        var values = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 4) throw new IllegalArgumentException("invalid IPv6 group");
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                int digit = c >= '0' && c <= '9' ? c - '0'
                        : c >= 'a' && c <= 'f' ? c - 'a' + 10
                        : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
                if (digit < 0) throw new IllegalArgumentException("invalid IPv6 group");
                values[i] = (values[i] << 4) | digit;
            }
        }
        return values;
    }

    private static void storeGroups(byte[] bytes, int start, int[] groups) {
        for (int i = 0; i < groups.length; i++) {
            bytes[2 * (start + i)] = (byte) (groups[i] >>> 8);
            bytes[2 * (start + i) + 1] = (byte) groups[i];
        }
    }

    private static byte[] ipv4(String text) {
        String[] parts = text.split("\\.", -1);
        if (parts.length != 4) throw new IllegalArgumentException("invalid IPv4 address");
        byte[] out = new byte[4];
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) throw new IllegalArgumentException("invalid IPv4 group");
            int value = 0;
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') throw new IllegalArgumentException("invalid IPv4 group");
                value = value * 10 + c - '0';
            }
            if (value > 255) throw new IllegalArgumentException("invalid IPv4 group");
            out[i] = (byte) value;
        }
        return out;
    }
}
