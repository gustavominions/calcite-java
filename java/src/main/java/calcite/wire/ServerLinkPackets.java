package calcite.wire;

import calcite.wire.MinecraftProtocol.State;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

/** Server-list menu links, common to Configuration and Play. This codec never opens a URI. */
public final class ServerLinkPackets {
    private static final int MAX_URI_UNITS = 32767;

    private ServerLinkPackets() {}

    public sealed interface Kind permits Known, Named {}
    public record Known(int id) implements Kind {}
    public record Named(NbtCodec.Tag label) implements Kind {
        public Named {
            if (!componentRoot(label)) throw new IllegalArgumentException("not a server link text component root");
        }
    }

    public record Link(Kind kind, String uri) {
        public Link {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(uri);
            if (uri.length() > MAX_URI_UNITS) throw new IllegalArgumentException("server link URI exceeds wire limit");
        }
    }

    public static byte[] write(State state, List<Link> links) throws IOException {
        var out = new PacketWriter().varInt(id(state)).varInt(links.size());
        for (var link : links) {
            switch (link.kind()) {
                case Known known -> out.bool(true).varInt(known.id());
                case Named named -> out.bool(false).raw(NbtCodec.writeNetwork(named.label()));
            }
            out.string(link.uri(), MAX_URI_UNITS);
            if (out.size() > TcpFrameCodec.MAX_INFLATED_BYTES) {
                throw new ProtocolException("server links exceed packet budget");
            }
        }
        return out.toByteArray();
    }

    public static List<Link> read(State state, byte[] body) throws IOException {
        if (body.length > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("server links exceed packet budget");
        var in = new PacketReader(body);
        if (in.varInt() != id(state)) throw new ProtocolException("expected server links");
        int count = in.count(Integer.MAX_VALUE);
        if (count > in.remaining() / 3) throw new ProtocolException("truncated server links list");
        var out = new ArrayList<Link>(Math.min(count, 256));
        for (int i = 0; i < count; i++) {
            Kind kind;
            if (in.bool()) {
                int known = in.varInt();
                kind = new Known(known >= 0 && known <= 9 ? known : 0);
            } else {
                var label = NbtCodec.readNetwork(in, NbtCodec.DEFAULT_LIMITS);
                if (!componentRoot(label)) throw new ProtocolException("not a server link text component root");
                kind = new Named(label);
            }
            out.add(new Link(kind, in.string(MAX_URI_UNITS)));
        }
        in.finish();
        return List.copyOf(out);
    }

    private static boolean componentRoot(NbtCodec.Tag tag) {
        return tag instanceof NbtCodec.StringTag || tag instanceof NbtCodec.CompoundTag || tag instanceof NbtCodec.ListTag;
    }

    private static int id(State state) {
        int id = PacketRegistry.id(state, CLIENTBOUND, "server_links");
        if (id < 0) throw new IllegalArgumentException("server links not available in " + state);
        return id;
    }
}
