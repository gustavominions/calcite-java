package calcite.wire;

import static calcite.wire.MinecraftProtocol.State.PLAY;

final class PlayPacketSupport {
    static final int MAX_STRING = 32767;
    static final int MAX_PAYLOAD = TcpFrameCodec.MAX_INFLATED_BYTES;
    private PlayPacketSupport() {}
    static int id(PacketRegistry.Direction direction, String name) {
        int id = PacketRegistry.id(PLAY, direction, name);
        if (id < 0) throw new IllegalStateException("No pinned Play ID for " + name);
        return id;
    }
    static PacketReader reader(byte[] body) throws ProtocolException {
        if (body.length > MAX_PAYLOAD) throw new ProtocolException("Play packet exceeds wire budget");
        return new PacketReader(body);
    }
    static PacketReader expect(byte[] body, int id) throws ProtocolException {
        var r = reader(body);
        if (r.varInt() != id) throw new ProtocolException("Expected Play packet ID " + id);
        return r;
    }
    static int count(PacketReader r, int maximum, int bytesPerElement) throws ProtocolException {
        int n = r.count(maximum);
        if (n > r.remaining() / bytesPerElement) throw new ProtocolException("truncated Play list");
        return n;
    }
    static byte[] finish(PacketWriter w) throws ProtocolException {
        if (w.size() > MAX_PAYLOAD) throw new ProtocolException("Play packet exceeds wire budget");
        return w.toByteArray();
    }
}
