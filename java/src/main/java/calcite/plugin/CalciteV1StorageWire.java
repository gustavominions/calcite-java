package calcite.plugin;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Version 1 of the negotiated chunk-storage provider's invocation payload. */
public final class CalciteV1StorageWire {
    private static final int VERSION = 1;
    private static final int OPEN_SECTIONS = 1;
    private static final int REVISION_BYTES = 16;
    private static final int BITMAP_WORDS = 16;

    private CalciteV1StorageWire() {}

    public enum Kind {
        CHUNK(0), ENTITIES(1), POI(2);

        private final int wire;
        Kind(int wire) { this.wire = wire; }
    }

    public record Position(int x, int z) {}
    public record Key(Kind kind, Position position) {
        public Key {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(position);
        }
    }

    public record Revision(byte[] bytes) {
        public Revision {
            if (bytes.length != REVISION_BYTES) throw new IllegalArgumentException("revision needs 16 bytes");
            bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public boolean equals(Object other) {
            return other instanceof Revision revision && Arrays.equals(bytes, revision.bytes);
        }
        @Override public int hashCode() { return Arrays.hashCode(bytes); }
    }

    /** Sequence, format, and handle use their unsigned wire bits in Java integer types. */
    public record Mutation(long sequence, Optional<Revision> base, Revision next) {
        public Mutation {
            Objects.requireNonNull(base);
            Objects.requireNonNull(next);
        }
    }

    public sealed interface Request
            permits Open, Close, Read, Save, Delete, Flush, Presence, Scan, ReadSections, SaveSections {}

    public record Open(Revision world, String dimension, int format, long handle) implements Request {}
    public record Close() implements Request {}
    public record Read(Key key) implements Request {}
    public record Save(Key key, Mutation mutation, byte[] nbt) implements Request {
        public Save { nbt = nbt.clone(); }
        @Override public byte[] nbt() { return nbt.clone(); }
    }
    public record Delete(Key key, Mutation mutation) implements Request {}
    public record Flush(long sequence) implements Request {}
    public record Presence(Key region) implements Request {}
    public record Scan(Kind kind) implements Request {}
    public record ReadSections(Position position) implements Request {}
    public record SaveSections(Position position, Mutation mutation, boolean snapshot, byte[] sections)
            implements Request {
        public SaveSections { sections = sections.clone(); }
        @Override public byte[] sections() { return sections.clone(); }
    }

    public sealed interface Reply
            permits Ok, SectionDeltas, Found, Absent, Corrupt, Failed, Conflict, Accepted, Durable, Present, Regions {}

    public record Ok() implements Reply {}
    public record SectionDeltas() implements Reply {}
    public record Found(Revision revision, byte[] nbt) implements Reply {
        public Found { nbt = nbt.clone(); }
        @Override public byte[] nbt() { return nbt.clone(); }
    }
    public record Absent() implements Reply {}
    public record Corrupt(String reason) implements Reply {}
    public record Failed(boolean retryable, String reason) implements Reply {}
    public record Conflict() implements Reply {}
    public record Accepted(Revision revision) implements Reply {}
    public record Durable(long sequence) implements Reply {}
    public record Present(List<Long> bitmap) implements Reply {
        public Present { bitmap = List.copyOf(bitmap); }
    }
    public record Regions(List<Position> regions) implements Reply {
        public Regions { regions = List.copyOf(regions); }
    }

    public static byte[] encodeRequest(Request request) {
        var out = new Writer();
        out.i32(VERSION);
        switch (request) {
            case Open open -> {
                out.i32(0);
                out.revision(open.world());
                out.string(open.dimension());
                out.i32(open.format());
                out.i64(open.handle());
            }
            case Close ignored -> out.i32(1);
            case Read read -> {
                out.i32(2);
                out.key(read.key());
            }
            case Save save -> {
                out.i32(3);
                out.mutation(save.key(), save.mutation());
                out.blob(save.nbt);
            }
            case Delete delete -> {
                out.i32(4);
                out.mutation(delete.key(), delete.mutation());
            }
            case Flush flush -> {
                out.i32(5);
                out.i64(flush.sequence());
            }
            case Presence presence -> {
                out.i32(6);
                out.key(presence.region());
            }
            case Scan scan -> {
                out.i32(7);
                out.bytes.write(scan.kind().wire);
            }
            case ReadSections read -> {
                out.i32(8);
                out.key(new Key(Kind.CHUNK, read.position()));
            }
            case SaveSections save -> {
                out.i32(9);
                out.mutation(new Key(Kind.CHUNK, save.position()), save.mutation());
                out.bytes.write(save.snapshot() ? 1 : 0);
                out.blob(save.sections);
            }
        }
        return out.bytes.toByteArray();
    }

    /** The original reply is interpreted in the context of the exact request. */
    public static Optional<Reply> decodeReply(Request request, byte[] bytes) {
        Objects.requireNonNull(request);
        if (bytes.length == 0) return Optional.empty();
        var in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        Reply result = switch (Byte.toUnsignedInt(in.get())) {
            case 0 -> decodeOk(request, in);
            case 1 -> !in.hasRemaining() && (request instanceof Read || request instanceof ReadSections)
                    ? new Absent() : null;
            case 2 -> {
                var reason = lastString(in);
                yield reason == null ? null : new Corrupt(reason);
            }
            case 3 -> {
                if (!in.hasRemaining()) yield null;
                int permanence = Byte.toUnsignedInt(in.get());
                if (permanence > 1) yield null;
                var reason = lastString(in);
                yield reason == null ? null : new Failed(permanence == 0, reason);
            }
            case 4 -> !in.hasRemaining() && (request instanceof Save || request instanceof SaveSections
                    || request instanceof Delete) ? new Conflict() : null;
            default -> null;
        };
        return Optional.ofNullable(result);
    }

    private static Reply decodeOk(Request request, ByteBuffer in) {
        return switch (request) {
            case Open ignored -> {
                if (!in.hasRemaining()) yield new Ok();
                if (in.remaining() != Integer.BYTES) yield null;
                yield switch (in.getInt()) {
                    case 0 -> new Ok();
                    case OPEN_SECTIONS -> new SectionDeltas();
                    default -> null;
                };
            }
            case Close ignored -> in.hasRemaining() ? null : new Ok();
            case Read ignored -> found(in);
            case ReadSections ignored -> found(in);
            case Save save -> accepted(in, save.mutation().next());
            case Delete delete -> accepted(in, delete.mutation().next());
            case SaveSections save -> accepted(in, save.mutation().next());
            case Flush ignored -> in.remaining() == Long.BYTES ? new Durable(in.getLong()) : null;
            case Presence ignored -> {
                if (in.remaining() != BITMAP_WORDS * Long.BYTES) yield null;
                var words = new ArrayList<Long>(BITMAP_WORDS);
                while (in.hasRemaining()) words.add(in.getLong());
                yield new Present(words);
            }
            case Scan ignored -> {
                if (in.remaining() < Integer.BYTES) yield null;
                int count = in.getInt();
                if (in.remaining() % (2 * Integer.BYTES) != 0
                        || count != in.remaining() / (2 * Integer.BYTES)) yield null;
                var regions = new ArrayList<Position>(count);
                while (in.hasRemaining()) regions.add(new Position(in.getInt(), in.getInt()));
                yield new Regions(regions);
            }
        };
    }

    private static Reply found(ByteBuffer in) {
        if (in.remaining() < REVISION_BYTES + Integer.BYTES) return null;
        var revision = readRevision(in);
        var blob = lastBlob(in);
        if (blob == null) return null;
        var payload = new byte[blob.remaining()];
        blob.get(payload);
        return new Found(revision, payload);
    }

    private static Reply accepted(ByteBuffer in, Revision expected) {
        return in.remaining() == REVISION_BYTES && readRevision(in).equals(expected)
                ? new Accepted(expected) : null;
    }

    private static Revision readRevision(ByteBuffer in) {
        byte[] bytes = new byte[REVISION_BYTES];
        in.get(bytes);
        return new Revision(bytes);
    }

    private static ByteBuffer lastBlob(ByteBuffer in) {
        if (in.remaining() < Integer.BYTES || in.getInt() != in.remaining()) return null;
        return in.slice();
    }

    private static String lastString(ByteBuffer in) {
        var blob = lastBlob(in);
        if (blob == null) return null;
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(blob).toString();
        } catch (CharacterCodingException invalid) {
            return null;
        }
    }

    private static final class Writer {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        void i32(int value) {
            for (int shift = 0; shift < Integer.SIZE; shift += Byte.SIZE) bytes.write(value >>> shift);
        }
        void i64(long value) {
            for (int shift = 0; shift < Long.SIZE; shift += Byte.SIZE) bytes.write((int) (value >>> shift));
        }
        void revision(Revision revision) { bytes.writeBytes(revision.bytes); }
        void blob(byte[] blob) {
            i32(blob.length);
            bytes.writeBytes(blob);
        }
        void string(String string) {
            ByteBuffer encoded;
            try {
                encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(string));
            } catch (CharacterCodingException invalid) {
                throw new IllegalArgumentException("invalid dimension unicode", invalid);
            }
            i32(encoded.remaining());
            while (encoded.hasRemaining()) bytes.write(encoded.get());
        }
        void key(Key key) {
            bytes.write(key.kind().wire);
            i32(key.position().x());
            i32(key.position().z());
        }
        void mutation(Key key, Mutation mutation) {
            key(key);
            i64(mutation.sequence());
            bytes.write(mutation.base().isPresent() ? 1 : 0);
            mutation.base().ifPresent(this::revision);
            revision(mutation.next());
        }
    }
}
