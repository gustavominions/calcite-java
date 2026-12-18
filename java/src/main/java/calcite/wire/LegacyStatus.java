package calcite.wire;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Pre-1.7 server-list ping, from protocol/legacy.calx. */
public final class LegacyStatus {
    public enum Kind { MODERN, V0, V1 }

    /** The host is present only for the 1.6 PingHost form. */
    public record Probe(Kind kind, String host) {}
    private static final Probe MODERN = new Probe(Kind.MODERN, null);
    private static final Probe V0 = new Probe(Kind.V0, null);
    private static final Probe V1 = new Probe(Kind.V1, null);

    private LegacyStatus() {}

    /** Decide once, on the first read, without consuming any bytes of a modern connection. */
    public static Probe classify(ByteBuffer firstRead) {
        var in = firstRead.slice().order(ByteOrder.BIG_ENDIAN);
        if (!in.hasRemaining() || Byte.toUnsignedInt(in.get()) != 0xfe) return MODERN;
        if (!in.hasRemaining()) return V0;
        if (in.get() != 1) return MODERN;
        if (!in.hasRemaining()) return V1;
        if (Byte.toUnsignedInt(in.get()) != 0xfa || !"MC|PingHost".equals(readText(in)) || in.remaining() < 2) {
            return MODERN;
        }
        int payload = Short.toUnsignedInt(in.getShort());
        if (payload != in.remaining() || !in.hasRemaining() || Byte.toUnsignedInt(in.get()) < 73) return MODERN;
        String host = readText(in);
        if (host == null || in.remaining() < 4 || in.getInt() > 65_535) return MODERN;
        return new Probe(Kind.V1, host);
    }

    private static String readText(ByteBuffer in) {
        if (in.remaining() < 2) return null;
        int length = in.getShort();
        if (length < 0 || (in.remaining() >>> 1) < length) return null;
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            char current = in.getChar();
            if (Character.isHighSurrogate(current) && i + 1 < length) {
                char next = in.getChar(in.position());
                if (Character.isLowSurrogate(next)) {
                    out.append(current).append(in.getChar());
                    i++;
                    continue;
                }
            }
            out.append(Character.isSurrogate(current) ? '\ufffd' : current);
        }
        return out.toString();
    }

    /** A raw disconnect response with UTF-16BE text, not a modern VarInt packet. */
    public static byte[] response(Kind kind, WireServer.Status status) {
        String description = status.description();
        String text = switch (kind) {
            case V0 -> description + "§" + status.onlinePlayers() + "§" + status.maxPlayers();
            case V1 -> "§1\0" + "127\0" + MinecraftProtocol.VERSION_NAME + "\0" + description + "\0"
                    + status.onlinePlayers() + "\0" + status.maxPlayers();
            case MODERN -> throw new IllegalArgumentException("not a legacy ping");
        };
        var out = new PacketWriter(3 + text.length() * 2).u8(0xff).u16(text.length());
        for (int i = 0; i < text.length(); i++) out.u16(text.charAt(i));
        return out.toByteArray();
    }
}
