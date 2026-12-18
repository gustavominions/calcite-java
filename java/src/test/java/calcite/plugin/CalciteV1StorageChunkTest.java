package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import calcite.world.ChunkSectionNbt;
import calcite.world.RuntimePalette;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static calcite.plugin.CalciteV1StorageSections.*;
import static calcite.plugin.CalciteV1StorageSession.*;
import static calcite.plugin.CalciteV1StorageWire.*;

public final class CalciteV1StorageChunkTest {
    private static final String WORLD = "01000000000000000000000000000000";
    private static final String DIMENSION = "minecraft:overworld";
    private static final String TARGET = "fixture:chunk";
    private static final ChunkPos POS = new ChunkPos(-2, 3);
    private static final Key KEY = new Key(Kind.CHUNK, new Position(POS.x(), POS.z()));
    private static final Revision NEXT = wireRevision(9);

    public static void main(String[] args) throws IOException {
        sectionProjection();
        saveAndReopen();
    }

    private static void sectionProjection() throws IOException {
        var fields = Map.of("extra_z", integer("extra_z", 1), "xPos", integer("xPos", POS.x()),
                "extra_a", integer("extra_a", 2), "DataVersion", integer("DataVersion", 5141),
                "zPos", integer("zPos", POS.z()), "status", field("status", new NbtCodec.StringTag("minecraft:full")));
        var state = new State(9, Map.of(-1, section(-8), 2, section(4), 0, section(4)), fields);
        var session = session(() -> (host, token, kind, target, length) -> {
            var in = input(host, token, length);
            byte[] bytes = switch (in.getInt(4)) {
                case 0 -> new byte[]{0, 1, 0, 0, 0};
                case 8 -> {
                    eq(KEY, key(in));
                    yield found(NEXT, state.encodeSnapshot());
                }
                case 1 -> new byte[]{0};
                default -> throw new AssertionError("unexpected section operation");
            };
            return reply(host, token, bytes);
        });
        eq(Optional.empty(), session.open(WORLD, DIMENSION, 1));
        var joined = session.load(KEY).orElseThrow();
        try (var stream = CalciteV1StorageChunkTest.class.getResourceAsStream("storage-chunk-join.txt")) {
            if (stream == null) throw new AssertionError("missing pinned chunk join fixture");
            var hex = HexFormat.of();
            eq(new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList(),
                    List.of(hex.formatHex(joinChunkSections(new State()).bytes()), hex.formatHex(joined.bytes())));
        }
        var chunk = ChunkNbtDocument.read(joined.bytes());
        eq(POS, chunk.position());
        eq(Optional.of("minecraft:full"), chunk.status());
        eq(List.of(4, 4, -8), chunk.sections().stream().map(ChunkSectionNbt::y).toList());
        eq(Optional.empty(), session.close());
    }

    private static void saveAndReopen() throws IOException {
        var media = new MemoryMedia();
        var session = session(() -> new MemoryWorker(media));
        eq(Optional.empty(), session.open(WORLD, DIMENSION, 1));
        eq(Optional.empty(), session.load(KEY));
        eq(Optional.empty(), session.load(new Key(Kind.ENTITIES, KEY.position()))); // revisioned tombstone
        try {
            session.load(new Key(Kind.POI, KEY.position()));
            throw new AssertionError("a failed read was reported as absent");
        } catch (IOException expected) {
            eq("busy", expected.getMessage());
        }
        var registry = new ChunkSectionNbt.Registry() {
            @Override public int size() { return 1; }
            @Override public NbtCodec.Tag encode(int id) { return new NbtCodec.StringTag("minecraft:stone"); }
            @Override public int decode(NbtCodec.Tag name) { eq(encode(0), name); return 0; }
        };
        var kind = RuntimePalette.Kind.BLOCK_STATES;
        var chunk = ChunkNbtDocument.createFull(POS, -4).withSection(ChunkSectionNbt.create(-4)
                .withPalette(kind, registry, new RuntimePalette(kind, registry.size(), 0)));
        var saved = new Value(chunk.bytes());
        // This fixed fence stands for a mutation already synced by the original journal owner.
        eq(new Written(), session.write(new Write(KEY, Optional.of(new Fence(Optional.empty(), NEXT)),
                Optional.of(saved), Optional.empty())));
        eq(null, media.nbt);
        eq(Optional.empty(), session.flush());
        eq(Optional.empty(), session.close());

        eq(Optional.empty(), session.open(WORLD, DIMENSION, 2));
        var loaded = session.load(KEY).orElseThrow();
        eq(saved, loaded);
        var decoded = ChunkNbtDocument.read(loaded.bytes());
        eq(POS, decoded.position());
        eq(Optional.of("minecraft:full"), decoded.status());
        var palette = decoded.section(-4).orElseThrow().palette(kind, registry).orElseThrow();
        eq(0, palette.bits());
        eq(0, palette.get(4095));
        eq(Optional.empty(), session.close());
    }

    private static final class MemoryMedia { byte[] nbt; }

    private static final class MemoryWorker implements Worker {
        private final MemoryMedia media;
        private byte[] staged;
        MemoryWorker(MemoryMedia media) { this.media = media; }

        @Override public Outcome call(CalciteV1Core host, CalciteV1.ContextToken token, int kind, long target, int length) {
            var in = input(host, token, length);
            byte[] output = switch (in.getInt(4)) {
                case 0, 1 -> new byte[]{0};
                case 2 -> {
                    var key = key(in);
                    eq(KEY.position(), key.position());
                    yield switch (key.kind()) {
                        case CHUNK -> media.nbt == null ? new byte[]{1} : found(NEXT, media.nbt);
                        case ENTITIES -> found(NEXT, new byte[0]);
                        case POI -> new byte[]{3, 0, 4, 0, 0, 0, 'b', 'u', 's', 'y'};
                    };
                }
                case 3 -> {
                    eq(KEY, key(in));
                    eq(1L, in.getLong());
                    eq((byte) 0, in.get());
                    byte[] revision = new byte[16];
                    in.get(revision);
                    eq(NEXT, new Revision(revision));
                    eq(in.remaining() - 4, in.getInt());
                    staged = new byte[in.remaining()];
                    in.get(staged);
                    yield le(new byte[17]).put((byte) 0).put(revision).array();
                }
                case 5 -> {
                    eq(1L, in.getLong(8));
                    media.nbt = staged;
                    yield le(new byte[9]).put((byte) 0).putLong(1).array();
                }
                default -> throw new AssertionError("unexpected chunk operation");
            };
            return reply(host, token, output);
        }
    }

    private static CalciteV1StorageSession session(Supplier<Worker> worker) {
        return select(List.of(new Offer("fixture", TARGET, 7, 8, 0, 1, new Account(), worker)), TARGET, 7);
    }

    private static ByteBuffer input(CalciteV1Core host, CalciteV1.ContextToken token, int length) {
        byte[] raw = new byte[length];
        eq(length, host.dispatch(6, token, raw, 0, length));
        var in = le(raw);
        eq(1, in.getInt(0));
        return in;
    }

    private static Key key(ByteBuffer in) {
        in.position(8);
        return new Key(Kind.values()[in.get()], new Position(in.getInt(), in.getInt()));
    }

    private static Outcome reply(CalciteV1Core host, CalciteV1.ContextToken token, byte[] bytes) {
        eq(0, host.dispatch(7, token, bytes, 0, bytes.length));
        return Outcome.finished(0);
    }

    private static byte[] found(Revision revision, byte[] nbt) {
        return le(new byte[21 + nbt.length]).put((byte) 0).put(revision.bytes()).putInt(nbt.length).put(nbt).array();
    }

    private static Value integer(String key, int value) throws IOException { return field(key, new NbtCodec.IntTag(value)); }
    private static Value field(String name, NbtCodec.Tag tag) throws IOException {
        return new Value(NbtCodec.writeNamed(new NbtCodec.Named(name, tag)));
    }
    private static Value section(int y) throws IOException {
        byte[] named = field("", ChunkSectionNbt.create(y).tag()).bytes();
        return new Value(Arrays.copyOfRange(named, 3, named.length));
    }

    private static ByteBuffer le(byte[] bytes) { return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); }
    private static void eq(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
