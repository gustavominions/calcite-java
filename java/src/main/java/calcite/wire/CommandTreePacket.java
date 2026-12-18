package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Brigadier wire representation; the upstream tree builder and authoritative commands are separate. */
public final class CommandTreePacket {
    private static final int ID = id(CLIENTBOUND,"commands"), MAX_NODES = 65536, MAX_LITERALS = 65536;
    private CommandTreePacket() {}
    public sealed interface Kind permits Root, Literal, Argument {}
    public record Root() implements Kind {}
    public record Literal(String name) implements Kind { public Literal { Objects.requireNonNull(name); } }
    public record Suggestion(int kind, List<String> literals) {
        public Suggestion {
            literals = List.copyOf(literals);
            if (kind < 0 || kind > 4 || (kind != 4 && !literals.isEmpty()) || literals.size() > MAX_LITERALS)
                throw new IllegalArgumentException("invalid suggestion provider");
        }
    }
    public record Argument(String name, int parser, byte[] properties, Optional<Suggestion> suggestion) implements Kind {
        public Argument { Objects.requireNonNull(name); properties = properties.clone(); Objects.requireNonNull(suggestion); }
        @Override public byte[] properties() { return properties.clone(); }
    }
    public record Node(Kind kind, boolean executable, boolean restricted, List<Integer> children, OptionalInt redirect) {
        public Node { Objects.requireNonNull(kind); children = List.copyOf(children); Objects.requireNonNull(redirect); }
    }
    public record Tree(List<Node> nodes, int root) { public Tree { nodes = List.copyOf(nodes); } }

    public static byte[] write(Tree tree) throws IOException {
        checkTree(tree);
        var w = new PacketWriter().varInt(ID).varInt(tree.nodes().size());
        for (Node n : tree.nodes()) {
            int flags = n.kind() instanceof Root ? 0 : n.kind() instanceof Literal ? 1 : 2;
            if (n.kind() instanceof Argument a && a.suggestion().isPresent()) flags |= 16;
            if (n.executable()) flags |= 4;
            if (n.redirect().isPresent()) flags |= 8;
            if (n.restricted()) flags |= 32;
            w.u8(flags).varInt(n.children().size());
            for (int index : n.children()) w.varInt(index);
            if (n.redirect().isPresent()) w.varInt(n.redirect().getAsInt());
            if (n.kind() instanceof Literal l) string(w,l.name());
            if (n.kind() instanceof Argument a) {
                if (a.properties.length > MAX_PAYLOAD) throw new ProtocolException("argument properties exceed wire budget");
                var propertyReader = new PacketReader(a.properties);
                readProperties(propertyReader,a.parser()); propertyReader.finish();
                string(w,a.name()); w.varInt(a.parser()).raw(a.properties);
                if (a.suggestion().isPresent()) {
                    var s = a.suggestion().get(); w.varInt(s.kind());
                    if (s.kind() == 4) {
                        w.varInt(s.literals().size()); for (String l : s.literals()) {
                            string(w,l);
                            if (w.size() > MAX_PAYLOAD) throw new ProtocolException("command tree exceeds wire budget");
                        }
                    }
                }
            }
            if (w.size() > MAX_PAYLOAD) throw new ProtocolException("command tree exceeds wire budget");
        }
        return finish(w.varInt(tree.root()));
    }
    public static Tree read(byte[] p) throws IOException {
        var r = expect(p,ID);
        int count = count(r,MAX_NODES,2);
        var nodes = new ArrayList<Node>(Math.min(count,256));
        for (int i = 0; i < count; i++) {
            int flags = r.u8();
            int kids = count(r,count,1);
            var children = new ArrayList<Integer>(Math.min(kids,256));
            for (int j = 0; j < kids; j++) children.add(r.varInt());
            var redirect = (flags & 8) != 0 ? OptionalInt.of(r.varInt()) : OptionalInt.empty();
            Kind kind = switch (flags & 3) {
                case 0 -> new Root();
                case 1 -> new Literal(r.string(MAX_STRING));
                case 2 -> {
                    String name = r.string(MAX_STRING); int parser = r.varInt(); int from = r.position();
                    readProperties(r,parser);
                    byte[] properties = Arrays.copyOfRange(p,from,r.position());
                    Optional<Suggestion> suggestion = (flags & 16) != 0 ? Optional.of(suggestion(r)) : Optional.empty();
                    yield new Argument(name,parser,properties,suggestion);
                }
                default -> throw new ProtocolException("a command node of an unknown kind");
            };
            nodes.add(new Node(kind,(flags & 4) != 0,(flags & 32) != 0,children,redirect));
        }
        var tree = new Tree(nodes,r.varInt());
        r.finish(); checkTree(tree);
        return tree;
    }
    private static void checkTree(Tree t) throws ProtocolException {
        var nodes = t.nodes();
        if (nodes.size() > MAX_NODES || t.root() < 0 || t.root() >= nodes.size()
                || !(nodes.get(t.root()).kind() instanceof Root)) throw new ProtocolException("invalid command tree root");
        int size=nodes.size();
        for (Node n : nodes) {
            if (n.children().size() > size) throw new ProtocolException("too many command children");
            for (int kid : n.children()) if (kid < 0 || kid >= size) throw new ProtocolException("invalid command child");
            if (n.redirect().isPresent() && (n.redirect().getAsInt() < 0 || n.redirect().getAsInt() >= size))
                throw new ProtocolException("invalid command redirect");
        }
    }
    private static void string(PacketWriter w,String s) throws ProtocolException {
        if (s.length() > MAX_STRING) throw new ProtocolException("command string exceeds wire budget");
        w.string(s,MAX_STRING);
    }
    private static Suggestion suggestion(PacketReader r) throws ProtocolException {
        int type = r.varInt();
        if (type < 0 || type > 4) throw new ProtocolException("unknown command suggestion provider");
        if (type != 4) return new Suggestion(type,List.of());
        int count = count(r,MAX_LITERALS,1);
        var values = new ArrayList<String>(Math.min(count,256));
        for (int i = 0; i < count; i++) values.add(r.string(MAX_STRING));
        return new Suggestion(type,values);
    }
    private static void readProperties(PacketReader r,int parser) throws IOException {
        if (parser < 0 || parser >= 63) throw new ProtocolException("unknown pinned command argument type");
        switch (parser) {
            case 11, 15, 24, 29, 58 -> {
                int flags = r.u8(), size = parser == 11 || parser == 29 ? 8 : 4;
                for (int i = 0; i < Integer.bitCount(flags & 3); i++) {
                    if (size == 8) r.i64(); else r.i32();
                }
            }
            case 12, 48, 60, 61 -> r.u8();
            case 7, 8, 30, 31, 32, 50 -> r.varInt();
            case 41 -> {
                r.string(MAX_STRING);
                if (r.bool()) NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);
            }
            case 43, 45, 46 -> r.string(MAX_STRING);
            default -> { /* No serialized properties in pinned Calcite. */ }
        }
    }
}
