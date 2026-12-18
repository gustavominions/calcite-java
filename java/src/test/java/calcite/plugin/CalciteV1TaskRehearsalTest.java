package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import calcite.plugin.CalciteV1TaskRehearsal.Binding;

public final class CalciteV1TaskRehearsalTest {
    private static final long OLD = 0x0100_0001_0000_0042L, NEW = 0x0100_0002_0000_0042L;
    private static final long FIRST_ID = 4294967305L, OLD_LATE_ID = 4294967318L, FRESH_ID = 8589934614L;
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) {
        var lane = new CalciteV1TaskRehearsal("task-fixture", new UUID(0, 1), 4);
        lane.publish(new Binding(OLD, 9));
        lend(lane, 100, "first", OLD, 0, -1, new byte[]{0, -1, 66}, FIRST_ID, true, true);
        lend(lane, 100, "rollback", OLD, 0, 23, new byte[]{5}, 8589934601L, false, false);
        ready(lane, "before-barrier", 101, false, "-");
        barrier(lane, "first-barrier");
        ready(lane, "early", 100, false, "-");
        ready(lane, "configuring", 101, true, "-");
        ready(lane, "first-play", 101, false, "4294967305");
        lane.publish(new Binding(OLD, 22));
        consume(lane, "moved", 101, FIRST_ID, 22, OLD, -1, new byte[]{0, -1, 66});
        ready(lane, "once", 101, false, "-");
        equal(Optional.empty(), lane.take(101, FIRST_ID, false, (d, ctx, core) -> {
            throw new AssertionError("one-shot invoked twice");
        }));

        lend(lane, 102, "old-late", OLD, 1, 24, new byte[]{8}, OLD_LATE_ID, true, false);
        barrier(lane, "old-barrier");
        lane.publish(new Binding(NEW, 22));
        ready(lane, "after-reconnect", 103, false, "-");
        lend(lane, 104, "fresh", NEW, 0, 25, new byte[]{9, 0}, FRESH_ID, true, false);
        barrier(lane, "fresh-barrier");
        lane.finishQuit(OLD);
        ready(lane, "late-old-quit", 105, false, "8589934614");
        consume(lane, "new-session", 105, FRESH_ID, 22, NEW, 25, new byte[]{9, 0});
        defaultsOff();
        expiredLoan();
        cancelReleasesQuotaOnlyForItsOwnProposal();
    }

    private static void lend(CalciteV1TaskRehearsal lane, long tick, String label, long key, int delay, int callback,
                             byte[] captures, long id, boolean success, boolean probe) {
        int result = lane.lend(tick, (ctx, core) -> {
            byte[] mem = new byte[64];
            Arrays.fill(mem, (byte) 90);
            System.arraycopy(captures, 0, mem, 2, captures.length);
            int n = captures.length;
            if (probe) {
                status("invalid-owner", core.dispatch(90, ctx, mem, 5, key, 0, 0, 0, 2, n, 16), -1);
                status("unsupported-global-owner", core.dispatch(90, ctx, mem, 0, 0, 0, 0, 0, 2, n, 16), -4);
                status("wrong-kind", core.dispatch(90, ctx, mem, 1, 0, 0, 0, 0, 2, n, 16), -2);
                status("stale-owner", core.dispatch(90, ctx, mem, 1, key == OLD ? NEW : OLD, 0, 0, 0, 2, n, 16), -3);
                status("bad-output", core.dispatch(90, ctx, mem, 1, key, 0, 0, 0, 2, n, 60), -1);
                status("bad-captures", core.dispatch(90, ctx, mem, 1, key, 0, 0, 0, 63, 3, 16), -1);
                equal("5a5a5a5a5a5a5a5a", HEX.formatHex(mem, 16, 24));
            }
            int got = core.dispatch(90, ctx, mem, 1, key, delay, 0, callback, 2, n, 16);
            equal(0, got);
            long handle = ByteBuffer.wrap(mem, 16, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
            equal(CalciteV1.Handle.make(7, id, (int) (id >>> 32) + 1).raw(), handle);
            Arrays.fill(mem, 2, 2 + n, (byte) 127);
            System.out.printf("%s staged=%d handle=%s committed=%d%n", label, got, Long.toUnsignedString(handle),
                    success ? 1 : 0);
            return success ? 0 : -1;
        });
        equal(success ? 0 : -1, result);
    }

    private static void ready(CalciteV1TaskRehearsal lane, String label, long tick, boolean configuring, String want) {
        var ids = lane.ready(tick, configuring);
        String got = ids.isEmpty() ? "-" : String.join(",", ids.stream().map(Object::toString).toList());
        equal(want, got);
        System.out.printf("%s ready=%s%n", label, got);
    }

    private static void barrier(CalciteV1TaskRehearsal lane, String label) {
        var rejected = lane.barrier();
        equal(List.of(), rejected);
        System.out.printf("%s rejected=%d%n", label, rejected.size());
    }

    private static void consume(CalciteV1TaskRehearsal lane, String label, long tick, long id, int region,
                                long handle, int callback, byte[] expected) {
        var result = lane.take(tick, id, false, (d, ctx, core) -> {
            equal(2, d.kind());
            equal(Integer.toUnsignedLong(callback), d.target());
            equal(region, d.region());
            equal(handle, d.sessionHandle());
            equal(expected.length, d.inputLength());
            var mem = new byte[64];
            int read = core.dispatch(6, ctx, mem, 8, 16);
            equal(expected.length, read);
            String bytes = HEX.formatHex(mem, 8, 8 + expected.length);
            equal(HEX.formatHex(expected), bytes);
            equal(CalciteV1.UNSUPPORTED, core.dispatch(90, ctx, mem, 1, handle, 1, 0, 0, 0, 0, 16));
            equal(CalciteV1.UNSUPPORTED, core.dispatch(91, ctx, mem, taskHandle(id)));
            System.out.printf("%s kind=%d target=%s region=%d session=%s input=%s status=%d%n",
                    label, d.kind(), Long.toUnsignedString(d.target()), d.region(), Long.toUnsignedString(d.sessionHandle()), bytes, read);
            return read;
        });
        equal(Optional.of(expected.length), result);
    }

    private static void defaultsOff() {
        var ctx = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, 1, 1);
        try (var core = new CalciteV1Core(new CalciteV1.Invocation(ctx, 0, 1), "fixture", new byte[0])) {
            equal(CalciteV1.UNSUPPORTED, core.dispatch(90, ctx, new byte[64], 1, OLD, 0, 0, 0, 0, 0, 16));
            equal(CalciteV1.UNSUPPORTED, core.dispatch(91, ctx, new byte[0], taskHandle(FIRST_ID)));
        }
    }

    private static void expiredLoan() {
        var lane = new CalciteV1TaskRehearsal("fixture", new UUID(0, 1), 1);
        lane.publish(new Binding(OLD, 9));
        var saved = new java.util.concurrent.atomic.AtomicReference<CalciteV1Core>();
        var tok = new java.util.concurrent.atomic.AtomicReference<CalciteV1.ContextToken>();
        lane.lend(0, (ctx, core) -> {
            saved.set(core);
            tok.set(ctx);
            try {
                lane.finishQuit(OLD);
                throw new AssertionError("owner changed within the loan");
            } catch (IllegalStateException expected) { /* owner turn is active */ }
            return 0;
        });
        equal(CalciteV1.STALE_CONTEXT, saved.get().dispatch(90, tok.get(), new byte[64],
                1, OLD, 0, 0, 0, 0, 0, 16));
        equal(CalciteV1.STALE_CONTEXT, saved.get().dispatch(91, tok.get(), new byte[0], taskHandle(FIRST_ID)));
    }

    private static long taskHandle(long id) {
        return CalciteV1.Handle.make(7, id, (int) (id >>> 32) + 1).raw();
    }

    private static void cancelReleasesQuotaOnlyForItsOwnProposal() {
        var lane = new CalciteV1TaskRehearsal("fixture", new UUID(0, 1), 1);
        lane.publish(new Binding(OLD, 9));
        var mem = new byte[8];
        equal(0, lane.lend(20, (ctx, core) -> core.dispatch(90, ctx, mem, 1, OLD, 0, 0, 8, 0, 0, 0)));
        equal(List.of(), lane.barrier());
        long firstHandle = ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong();
        equal(taskHandle(FIRST_ID), firstHandle);
        equal(0, lane.lend(20, (ctx, core) -> {
            equal(0, core.dispatch(91, ctx, mem, firstHandle));
            return core.dispatch(90, ctx, mem, 1, OLD, 0, 0, 9, 0, 0, 0);
        }));
        long replacement = 8_589_934_601L;
        equal(taskHandle(replacement), ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong());
        // Committed cancellation does not release its slot for other calls before the barrier.
        equal(-1, lane.lend(20, (ctx, core) -> core.dispatch(90, ctx, mem, 1, OLD, 0, 0, 9, 0, 0, 0)));
        equal(List.of(FIRST_ID), lane.ready(21, false));
        equal(Optional.empty(), lane.take(21, FIRST_ID, false, (delivery, ctx, core) -> {
            throw new AssertionError("cancelled task fired");
        }));
        equal(List.of(), lane.barrier());
        equal(List.of(replacement), lane.ready(21, false));
        equal(Optional.of(9), lane.take(21, replacement, false, (delivery, ctx, core) -> (int) delivery.target()));
    }

    private static void status(String label, int got, int expected) {
        equal(expected, got);
        System.out.printf("%s status=%d%n", label, got);
    }

    private static void equal(Object want, Object got) {
        if (!want.equals(got)) throw new AssertionError("expected " + want + ", got " + got);
    }
}
