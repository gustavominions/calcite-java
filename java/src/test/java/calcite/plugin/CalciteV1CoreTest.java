package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Golden protocol vectors derived from the pinned upstream abi_v1.calx and HostV1. */
public final class CalciteV1CoreTest {
    private CalciteV1CoreTest() {}

    public static void main(String[] args) throws InterruptedException {
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, false, 5, 8);
        var input = new byte[] {1, 0, -1};
        var memory = new byte[64];
        Arrays.fill(memory, (byte) 42);
        try (var host = new CalciteV1Core(new CalciteV1.Invocation(token, 1L << 63, 1), "çore", input)) {
            input[0] = 99;
            eq(-8, host.dispatch(999, new CalciteV1.ContextToken(0), memory));
            eq(-4, host.dispatch(999, token, memory));
            eq(-2, host.dispatch(8, token, memory, 0, 0, 0, 0, 0));
            eq(-1, host.dispatch(0, token, memory));
            eq(-1, host.dispatch(0, token, memory, -1));
            eq(-1, host.dispatch(0, token, memory, 61));
            eq(0, host.dispatch(0, token, memory, 60));
            range(new byte[] {1, 0, 1, 0}, memory, 60);
            eq(1, host.dispatch(1, token, memory, 0x1_0000_0000L));
            eq(0, host.dispatch(1, token, memory, 64));
            eq(1, host.dispatch(2, token, memory, 63));
            eq(0, host.dispatch(2, token, memory, -1));

            eq(-9, host.dispatch(135, token, memory, -1, 0));
            eq(5, host.dispatch(5, token, memory, -1, 0));
            eq(-1, host.dispatch(135, token, memory, 63, 2));
            eq(5, host.dispatch(135, token, memory, 0, 4));
            range(new byte[] {42, 42, 42, 42, 42}, memory, 0);
            eq(3, host.dispatch(6, token, memory, 10, 3));
            range(new byte[] {1, 0, -1}, memory, 10);
            eq(5, host.dispatch(135, token, memory, 0, 5));
            range("çore".getBytes(StandardCharsets.UTF_8), memory, 0);
            eq(-9, host.dispatch(135, token, memory, 0, 5));

            host.lastError("old");
            eq(3, host.dispatch(3, token, memory, 0, 0));
            host.lastError("newer");
            eq(5, host.dispatch(3, token, memory, 0, 0));
            host.lastError("newest");
            eq(5, host.dispatch(135, token, memory, 0, 5));
            range("newer".getBytes(StandardCharsets.UTF_8), memory, 0);

            eq(0, host.dispatch(7, token, memory, 10, 3));
            var output = host.output();
            output[0] = 61;
            memory[10] = 62;
            range(new byte[] {1, 0, -1}, host.output(), 0);
            eq(-1, host.dispatch(7, token, memory, Long.MIN_VALUE, 1));
            range(new byte[] {1, 0, -1}, host.output(), 0);
            eq(0, host.dispatch(7, token, memory, -1, 0));
            eq(0, host.output().length);

            memory[0] = (byte) 0xc0;
            memory[1] = (byte) 0xaf;
            eq(-1, host.dispatch(4, token, memory, 0x1_0000_0000L, 0, 2));
            eq(-13, host.dispatch(4, token, memory, 2, 0, 2));
            memory[0] = '\r';
            memory[1] = '\n';
            eq(0, host.dispatch(4, token, memory, 4, 0, 2));
            for (int i = 0; i < 126; i++) eq(0, host.dispatch(4, token, memory, 1, -1, 0));
            eq(-15, host.dispatch(4, token, memory, 1, -1, 0));
            eq(127, host.logs().size());
            if (!host.logs().subList(0, 1).equals(List.of(new CalciteV1Core.Log(4, "\r\n"))))
                throw new AssertionError("log contents");

            AtomicInteger foreign = new AtomicInteger();
            Thread thread = Thread.ofVirtual().start(() -> foreign.set(host.dispatch(0, token, memory, 0)));
            thread.join();
            eq(-8, foreign.get());
        }
        var noFeature = new CalciteV1Core(new CalciteV1.Invocation(token, 0, 0), "sample", new byte[0]);
        eq(-4, noFeature.dispatch(0, token, memory, 0));
        noFeature.close();
        eq(-8, noFeature.dispatch(0, token, memory, 0));

        try (var host = new CalciteV1Core(new CalciteV1.Invocation(token, 0, 1), "sample", new byte[0])) {
            byte[] big = new byte[65_537];
            eq(-15, host.dispatch(4, token, big, 0, 0, big.length));
            eq(0, host.dispatch(4, token, big, 0, 0, big.length - 1));
            eq(-15, host.dispatch(4, token, big, 0, 0, 1));
        }
        scratchTarget(token);
        System.out.println("CalciteV1CoreTest: ok (includes scratch target lifecycle)");
    }

    private static void scratchTarget(CalciteV1.ContextToken token) {
        var target = new byte[] {0, 37, -1, 19, 91};
        byte[] buf = new byte[16];
        long handle = 0x0800_0001_0000_0000L;
        long unknown = CalciteV1.Handle.make(8, 44, 25).raw();
        long stale = CalciteV1.Handle.make(8, 44, 0x80_0000).raw();
        var invocation = new CalciteV1.Invocation(token, 0, 1);
        try (var host = new CalciteV1Core(invocation, "targets", new byte[0], target)) {
            target[1] = 66; // host holds a snapshot
            eq(-2, host.dispatch(8, token, buf, 0, 0, 0, -1, 1));
            eq(-1, host.dispatch(8, token, buf, stale, 0, 0, -1, 1)); // range precedes dynamic-handle lookup
            eq(-2, host.dispatch(8, token, buf, unknown, 0, 0, 0, 1));
            eq(-3, host.dispatch(8, token, buf, stale, 0, 0, 0, 1));
            eq(0, host.dispatch(8, token, buf, handle, -1, -1, -1, 0)); // unsigned offset past EOF
            eq(0, host.dispatch(8, token, buf, handle, 5, -1, -1, 0)); // offset exactly at EOF
            eq(0, host.dispatch(8, token, buf, handle, 1, 0x1_0000_0000L, 0, 1)); // u32 length wraps
            eq(4, host.dispatch(8, token, buf, handle, 1, -1, 0, 3)); // truncated by EOF, retained
            range(new byte[4], buf, 0);
            eq(4, host.dispatch(135, token, buf, 5, 4));
            range(new byte[] {37, -1, 19, 91}, buf, 5);
            eq(2, host.dispatch(8, token, buf, handle, 2, 2, 14, 2));
            range(new byte[] {-1, 19}, buf, 14);
            eq(-4, host.dispatch(9, token, buf, handle));
            eq(-3, host.dispatch(9, token, buf, unknown));
            eq(-3, host.dispatch(9, token, buf, stale));
            eq(-2, host.dispatch(9, token, buf, 0L));
            eq(-8, host.dispatch(8, new CalciteV1.ContextToken(0), buf, handle, 0, 1, 0, 1));
        }
        try (var next = new CalciteV1Core(invocation, "other-plugin", new byte[0])) {
            eq(0, next.dispatch(8, token, buf, handle, 0, 1, 0, 1)); // no target leakage
            eq(-9, next.dispatch(135, token, buf, 0, buf.length));
        }
    }

    private static void eq(int expected, int actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + " got " + actual);
    }

    private static void range(byte[] expected, byte[] actual, int offset) {
        if (!Arrays.equals(expected, Arrays.copyOfRange(actual, offset, offset + expected.length)))
            throw new AssertionError("bytes differ at " + offset);
    }
}
