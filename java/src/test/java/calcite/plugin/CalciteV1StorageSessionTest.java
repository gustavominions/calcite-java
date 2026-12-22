package calcite.plugin;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static calcite.plugin.CalciteV1StorageSession.*;
import static calcite.plugin.CalciteV1StorageWire.*;

public final class CalciteV1StorageSessionTest {
    private static final String TARGET = "fixture:sections";
    private static final String WORLD = "01000000000000000000000000000000";
    private static final String DIMENSION = "minecraft:overworld";
    private static final long CLAIM = 0x0f80000000000000L;
    private static final Fence FIRST = new Fence(Optional.empty(), CalciteV1StorageSections.wireRevision(1));
    private static final CalciteV1StorageSections.Entry SNAPSHOT = new CalciteV1StorageSections.Entry(
            0, 1, true, List.of(), List.of());

    public static void main(String[] args) throws IOException {
        transcript();
        selectionAndLifecycle();
        currentStore();
    }

    private static void transcript() throws IOException {
        var lines = new ArrayList<String>();
        var workers = new ArrayList<MemoryWorker>();
        var offer = new Offer("fixture", TARGET, 7, CLAIM, 1L << 11, 1 | (1L << 2), new Account(), () -> {
            var started = new MemoryWorker();
            workers.add(started);
            return started;
        });
        var session = select(List.of(offer), TARGET, 7);
        lines.add("claim " + offer.format());
        eq(Optional.empty(), session.open(WORLD, DIMENSION, 23));
        lines.add("sections " + session.takesSections());
        for (int x : List.of(0, 1, 2)) lines.add(readLine(session.read(key(Kind.ENTITIES, x))));
        for (int x : List.of(0, 1)) lines.add(readLine(session.read(key(Kind.CHUNK, x))));
        lines.add(writeLine(session.write(write(0, null, null))));
        lines.add(writeLine(session.write(write(0, FIRST, null))));
        for (int x : List.of(0, 1, 2)) lines.add(writeLine(session.write(write(x, FIRST, SNAPSHOT))));
        eq(Optional.empty(), session.flush());
        lines.add("durable");
        lines.add(readLine(session.read(key(Kind.ENTITIES, 3))));
        eq(Optional.of("the storage callback faulted"), session.instanceFault());
        lines.add("faulted");
        eq(1, workers.getFirst().releases);
        eq(Optional.of("the storage instance is not live"), session.close());
        eq(Optional.empty(), session.open(WORLD, DIMENSION, 24));
        eq(Optional.empty(), session.close());
        lines.add("reopen and close");
        eq(1, workers.getLast().releases);
        check(workers.getLast().lastToken > workers.getFirst().lastToken);

        try (var stream = CalciteV1StorageSessionTest.class.getResourceAsStream("storage-session.txt")) {
            if (stream == null) throw new AssertionError("missing native provider transcript");
            eq(new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList(), lines);
        }
    }

    private static void currentStore() {
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.STORAGE, false, 1, 3);
        var region = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, 1, 3);
        byte[] out = new byte[10];
        Arrays.fill(out, (byte) 0x5a);
        byte[] unchanged = out.clone();
        long cap = 1L << 11, features = 1 | (1L << 2), handle = 0xfedcba9876543210L;
        try (var bare = new CalciteV1Core(new CalciteV1.Invocation(token, cap, features), "fixture", new byte[0]);
             var notStorage = new CalciteV1Core(new CalciteV1.Invocation(region, cap, features), "fixture", new byte[0]);
             var noGrant = CalciteV1Core.storageLoan(new CalciteV1.Invocation(token, 0, features), "fixture", new byte[0], handle);
             var noFeature = CalciteV1Core.storageLoan(new CalciteV1.Invocation(token, cap, 1), "fixture", new byte[0], handle)) {
            eq(-3, bare.storageCurrentHandle(token, out, 1));
            eq(CalciteV1.WRONG_PHASE, notStorage.storageCurrentHandle(region, out, 1));
            eq(CalciteV1.MISSING_CAPABILITY, noGrant.storageCurrentHandle(token, out, 1));
            eq(CalciteV1.UNSUPPORTED, noFeature.storageCurrentHandle(token, out, 1));
            check(Arrays.equals(unchanged, out));
        }

        var ops = new ArrayList<Integer>();
        final long[] expected = {handle};
        var offer = new Offer("fixture", TARGET, 7, CLAIM, cap, features, new Account(), () -> (host, ctx, kind, target, length) -> {
            check(target == CLAIM && target != expected[0]);
            eq(-1, host.storageCurrentHandle(ctx, out, 3));
            eq(-1, host.storageCurrentHandle(ctx, out, -1));
            eq(CalciteV1.STALE_CONTEXT, host.storageCurrentHandle(new CalciteV1.ContextToken(ctx.raw() ^ 1), out, 1));
            eq(CalciteV1.WRONG_PHASE, java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> host.storageCurrentHandle(ctx, out, 1)).join());
            eq(CalciteV1.UNSUPPORTED, host.dispatch(248, ctx, out, 1)); // not in the pinned binary contract
            check(Arrays.equals(unchanged, out));
            eq(0, host.storageCurrentHandle(ctx, out, 1));
            eq(expected[0], le(out).getLong(1));
            check(out[0] == 0x5a && out[9] == 0x5a);
            Arrays.fill(out, (byte) 0x5a);
            byte[] input = new byte[length];
            eq(length, host.dispatch(6, ctx, input, 0, length));
            int op = le(input).getInt(4);
            ops.add(op);
            byte[] response = switch (op) {
                case 0 -> {
                    eq(expected[0], le(input).getLong(length - 8));
                    yield new byte[]{0, 1, 0, 0, 0};
                }
                case 1 -> new byte[1];
                case 2, 8 -> new byte[]{1};
                case 3, 4, 9 -> new byte[]{4};
                case 5 -> new byte[9];
                case 6 -> new byte[129];
                case 7 -> new byte[5];
                default -> throw new AssertionError(op);
            };
            eq(0, host.dispatch(7, ctx, response, 0, response.length));
            return Outcome.finished(0);
        });
        var session = select(List.of(offer), TARGET, 7);
        for (long current : new long[]{handle, 41}) {
            expected[0] = current;
            eq(Optional.empty(), session.open(WORLD, DIMENSION, current));
            var entity = key(Kind.ENTITIES, 0);
            var chunk = key(Kind.CHUNK, 0);
            eq(new Missing(), session.read(entity));
            eq(new WriteConflict(), session.write(new Write(entity, Optional.of(FIRST),
                    Optional.of(new CalciteV1StorageSections.Value(new byte[]{10, 0})), Optional.empty())));
            eq(new WriteConflict(), session.write(new Write(entity, Optional.of(FIRST), Optional.empty(), Optional.empty())));
            eq(Optional.empty(), session.flush());
            eq(16, session.presence(chunk).size());
            eq(List.of(), session.regions(Kind.POI));
            eq(new Missing(), session.read(chunk));
            eq(new WriteConflict(), session.write(write(0, FIRST, SNAPSHOT)));
            eq(Optional.empty(), session.close());
            eq(List.of(0, 2, 3, 4, 5, 6, 7, 8, 9, 1), ops);
            ops.clear();
        }
    }

    private static void selectionAndLifecycle() {
        var account = new Account();
        var good = new Offer("fixture", TARGET, 7, CLAIM, 0, 1, account, () -> (host, token, kind, target, length) -> {
            byte[] in = new byte[length];
            eq(length, host.dispatch(6, token, in, 0, length));
            int op = le(in).getInt(4);
            if (op == 0) {
                eq(0, host.dispatch(7, token, new byte[]{0}, 0, 1));
                return Outcome.finished(5);
            }
            if (op == 5) {
                byte[] wrongSequence = {0, 1, 0, 0, 0, 0, 0, 0, 0};
                eq(0, host.dispatch(7, token, wrongSequence, 0, wrongSequence.length));
                return Outcome.finished(0);
            }
            if (op == 6) {
                byte[] bitmap = new byte[129];
                bitmap[1] = 1;
                eq(0, host.dispatch(7, token, bitmap, 0, bitmap.length));
                return Outcome.finished(0);
            }
            if (op == 7) {
                byte[] scan = le(new byte[13]).put((byte) 0).putInt(1).putInt(-3).putInt(9).array();
                eq(0, host.dispatch(7, token, scan, 0, scan.length));
                return Outcome.finished(0);
            }
            if (op == 2 && le(in).getInt(9) == 2)
                return new Outcome(OptionalInt.empty(), Optional.empty());
            return Outcome.faulted("provider trap");
        });
        refuse("no negotiated storage provider", () -> select(List.of(good), "fixture:section", 7));
        refuse("more than one", () -> select(List.of(good, good), TARGET, 8));
        refuse("pinned format 4294967295", () -> select(List.of(good), TARGET, -1));
        var session = select(List.of(good), TARGET, 7);
        eq(Optional.of("invalid provider world ID"), session.open("not-hex", DIMENSION, 1));
        eq(Optional.empty(), session.open(WORLD, DIMENSION, 1));
        check(!session.takesSections());
        eq(new WriteFailed("the provider did not negotiate section saves"), session.write(write(0, FIRST, SNAPSHOT)));
        eq(Optional.of("incorrect provider durability sequence"), session.flush());
        eq(1L, session.presence(key(Kind.CHUNK, 0)).getFirst());
        eq(List.of(new Position(-3, 9)), session.regions(Kind.CHUNK));
        eq(new ReadFailed(true, "the storage callback did not finish"), session.read(key(Kind.CHUNK, 2)));
        eq(Optional.of("the storage instance is not live"), session.close());
        eq(Optional.empty(), session.open(WORLD, DIMENSION, 2));
        eq(new ReadFailed(true, "provider trap"), session.read(key(Kind.CHUNK, 0)));
        eq(Optional.of("the storage instance is not live"), session.close());
        eq(Optional.empty(), session.open(WORLD, DIMENSION, 3));
        account.disable();
        eq(new ReadFailed(true, "the storage plugin is disabled"), session.read(key(Kind.CHUNK, 0)));
        refuse("no negotiated storage provider", () -> select(List.of(good), TARGET, 7));
    }

    private static class MemoryWorker implements Worker {
        long lastToken;
        int releases;
        CalciteV1Core expired;
        CalciteV1.ContextToken previous;

        @Override public Outcome call(CalciteV1Core host, CalciteV1.ContextToken token, int kind,
                                      long target, int length) {
            eq(CALL_KIND_PROVIDER, kind);
            eq(CLAIM, target);
            eq(CalciteV1.Scope.STORAGE.code(), token.scope());
            check(!token.inLoad() && token.slot() == 1 && token.raw() > lastToken);
            if (expired != null)
                eq(CalciteV1.STALE_CONTEXT, expired.dispatch(6, previous, new byte[8], 0, 8));
            expired = host;
            previous = token;
            lastToken = token.raw();
            byte[] input = new byte[length];
            eq(length, host.dispatch(6, token, input, 0, length));
            eq(CalciteV1.WRONG_SCOPE, host.dispatch(169, token, new byte[16], 0, 0, 7, 8));
            var wire = le(input);
            eq(1, wire.getInt(0));
            byte[] output = switch (wire.getInt(4)) {
                case 0 -> {
                    eq(7, wire.getInt(length - 12));
                    check(wire.getLong(length - 8) != 0);
                    yield new byte[]{0, 1, 0, 0, 0};
                }
                case 1 -> new byte[]{0};
                case 2 -> switch (wire.getInt(9)) {
                    case 0 -> new byte[]{1};
                    case 1 -> new byte[]{3, 0, 4, 0, 0, 0, 98, 117, 115, 121};
                    case 2 -> {
                        byte[] tombstone = new byte[21];
                        Arrays.fill(tombstone, 1, 17, (byte) 2);
                        yield tombstone;
                    }
                    default -> new byte[]{0, 1};
                };
                case 5 -> {
                    eq(2L, wire.getLong(8));
                    yield le(new byte[9]).put((byte) 0).putLong(wire.getLong(8)).array();
                }
                case 8 -> {
                    long revision = wire.getInt(9) == 0 ? 3 : 4;
                    yield le(new byte[45]).put((byte) 0).putLong(revision).putLong(0)
                            .putInt(24).putLong(0).putLong(3).putInt(0).putInt(0).array();
                }
                case 9 -> {
                    int x = wire.getInt(9);
                    eq(x == 0 ? 1L : 2L, wire.getLong(17));
                    int offset = input[25] == 0 ? 26 : 42;
                    check(wire.getLong(offset) != 0);
                    if (x == 1) yield new byte[]{4};
                    var ack = new ByteArrayOutputStream();
                    ack.write(0);
                    ack.write(input, offset, 16);
                    yield ack.toByteArray();
                }
                default -> throw new AssertionError("unexpected operation " + wire.getInt(4));
            };
            eq(0, host.dispatch(7, token, output, 0, output.length));
            return Outcome.finished(0);
        }

        @Override public void release() {
            if (expired != null)
                eq(CalciteV1.STALE_CONTEXT, expired.dispatch(6, previous, new byte[8], 0, 8));
            if (expired != null)
                eq(CalciteV1.STALE_CONTEXT, expired.storageCurrentHandle(previous, new byte[8], 0));
            releases++;
        }
    }

    private static Write write(int x, Fence fence, CalciteV1StorageSections.Entry sections) {
        return new Write(key(Kind.CHUNK, x), Optional.ofNullable(fence), Optional.empty(),
                Optional.ofNullable(sections));
    }

    private static Key key(Kind kind, int x) { return new Key(kind, new Position(x, 0)); }

    private static String readLine(ReadResult result) {
        return switch (result) {
            case Missing ignored -> "absent";
            case CalciteV1StorageSession.Record read when read.payload().isEmpty() -> "tombstone";
            case Sections read -> "section snapshot " + read.state().revision();
            case Broken broken -> "corrupt: " + broken.reason();
            case ReadFailed failed -> "failed " + failed.retryable() + ": " + failed.reason();
            default -> throw new AssertionError(result);
        };
    }

    private static String writeLine(WriteResult result) {
        return switch (result) {
            case Written ignored -> "accepted";
            case WriteConflict ignored -> "conflict";
            case WriteFailed failed -> "rejected: " + failed.reason();
        };
    }

    private static ByteBuffer le(byte[] bytes) { return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); }
    private static void check(boolean result) { if (!result) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
    private static void refuse(String expected, Runnable task) {
        try { task.run(); } catch (IllegalArgumentException error) {
            if (error.getMessage().contains(expected)) return;
            throw new AssertionError(error);
        }
        throw new AssertionError("accepted: " + expected);
    }
}
