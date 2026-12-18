package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import static calcite.plugin.CalciteV1JoinQuit.Event.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;

public final class CalciteV1EventRegistrationTest {
    private static final long CORE = 1, EVENTS = 1, CUSTOM = 1 << 10, FOREIGN = 65537, OWN = 65536;
    private static final long START_HANDLE = 0x0e00_0001_0000_0123L;
    private CalciteV1EventRegistrationTest() {}
    public static void main(String[] args) {
        byte[] mem = new byte[32];
        var token = token(CalciteV1.Scope.GLOBAL, true);
        var all = new CalciteV1.Invocation(token, EVENTS, CORE | CUSTOM);
        var binding = new CalciteV1EventRegistration.Binding(0x123,
                Map.of(OWN, "first", FOREIGN, "custom-owner"));
        var first = CalciteV1EventRegistration.lend(all, "first", binding, core -> {
            eq(-8, core.dispatch(74, new CalciteV1.ContextToken(0), mem, 3, 0, 0));
            eq(-1, core.dispatch(74, token, mem, 58, 0, 0));
            eq(-1, core.dispatch(74, token, mem, 0xffff, 0, 0));
            eq(-1, core.dispatch(74, token, mem, 0x1_0000_0000L, 0, 0));
            eq(-1, core.dispatch(74, token, mem, 3, 0x1_0000_0000L, 0));
            eq(-1, core.dispatch(74, token, mem, 3, 4, 0));
            eq(-1, core.dispatch(74, token, mem, 3, 0, 25));
            eq(-10, core.dispatch(74, token, mem, OWN, 0, 0));
            eq(-9, core.dispatch(74, token, mem, FOREIGN + 1, 0, 0));
            eq(0, core.dispatch(74, token, mem, 3, 3, 24)); // register observe before early
            word(START_HANDLE, mem, 24);
            eq(-12, core.dispatch(74, token, mem, 3, 3, 0));
            word(0, mem, 0); // duplicate did not write a handle
            eq(0, core.dispatch(74, token, mem, 3, 0, 0));
            word(START_HANDLE + 1, mem, 0);
            eq(0, core.dispatch(74, token, mem, 4, 1, 0));
            word(START_HANDLE + 2, mem, 0);
            eq(0, core.dispatch(74, token, mem, 57, 1, 0)); // new in the pinned minor, still a built-in
            word(START_HANDLE + 3, mem, 0);
            eq(0, core.dispatch(74, token, mem, FOREIGN, 1, 0));
            word(START_HANDLE + 4, mem, 0);
            return 3;
        });
        var committed = first.plan().orElseThrow();
        if (first.status() != 3 || committed.nextSubscription() != 0x128
                || !committed.eventMasks().equals(Map.of(3L, 9, 4L, 2, 57L, 2, FOREIGN, 2)))
            throw new AssertionError("committed mask or sequence");
        var secondBinding = new CalciteV1EventRegistration.Binding(committed.nextSubscription(), Map.of());
        var second = CalciteV1EventRegistration.lend(all, "second", secondBinding, core -> {
            eq(0, core.dispatch(74, token, mem, 3, 0, 0));
            word(START_HANDLE + 5, mem, 0);
            eq(0, core.dispatch(74, token, mem, 3, 1, 0));
            return 0;
        }).plan().orElseThrow();
        var plan = CalciteV1EventRegistration.joinQuitRoutes(JOIN, List.of(committed, second));
        var expected = List.of(new CalciteV1EventRegistration.Route("first", EARLY, 0x1_0000_0003L),
                new CalciteV1EventRegistration.Route("second", EARLY, 0x1_0000_0003L),
                new CalciteV1EventRegistration.Route("second", NORMAL, 0x2_0000_0003L),
                new CalciteV1EventRegistration.Route("first", OBSERVE, 0x4_0000_0003L));
        if (!plan.equals(expected)) throw new AssertionError("route precedence: " + plan);
        if (!CalciteV1EventRegistration.joinQuitRoutes(QUIT, List.of(committed, second))
                .equals(List.of(new CalciteV1EventRegistration.Route("first", NORMAL, 4))))
            throw new AssertionError("single-priority target");

        var failed = CalciteV1EventRegistration.lend(all, "failed", binding, core -> {
            eq(0, core.dispatch(74, token, mem, 3, 0, 0));
            word(START_HANDLE, mem, 0);
            return -10;
        });
        if (failed.status() != -10 || failed.plan().isPresent()) throw new AssertionError("failed load leaked plan");
        var coreOnly = new CalciteV1.Invocation(token, EVENTS, CORE);
        CalciteV1EventRegistration.lend(coreOnly, "bounded", binding, core -> {
            eq(-4, core.dispatch(74, token, mem, FOREIGN, 0, 0));
            eq(0, core.dispatch(74, token, mem, 3, 0, 0));
            for (int i = 1; i < 32768; i++) eq(-12, core.dispatch(74, token, mem, 3, 0, 0));
            eq(-15, core.dispatch(74, token, mem, 4, 0, 0)); // duplicates consumed budget
            return 0;
        });
        try (var unbound = new CalciteV1Core(all, "no-binding", new byte[0])) {
            eq(-6, unbound.dispatch(74, token, mem, 3, 0, 0));
            eq(-9, unbound.dispatch(74, token, mem, FOREIGN, 0, 0));
        }
        gate(CalciteV1.Scope.REGION, true, EVENTS, CORE, -5);
        gate(CalciteV1.Scope.GLOBAL, false, EVENTS, CORE, -6);
        gate(CalciteV1.Scope.GLOBAL, true, 0, 0, -4);
        gate(CalciteV1.Scope.GLOBAL, true, 0, CORE, -7);
        System.out.println("CalciteV1EventRegistrationTest: ok (wire validation, masks, handles, rollback, owner and load order)");
    }

    private static void gate(CalciteV1.Scope scope, boolean load, long cap, long features, int expected) {
        var t = token(scope, load);
        try (var core = new CalciteV1Core(new CalciteV1.Invocation(t, cap, features), "gate", new byte[0])) {
            eq(expected, core.dispatch(74, t, new byte[0], -1, -1, -1));
        }
    }
    private static CalciteV1.ContextToken token(CalciteV1.Scope scope, boolean load) {
        return CalciteV1.ContextToken.make(scope, load, 8, 0);
    }
    private static void word(long expected, byte[] mem, int ptr) {
        long got = ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(ptr);
        if (got != expected) throw new AssertionError("wrong handle bytes: " + Long.toHexString(got));
    }
    private static void eq(int expected, int got) { if (expected != got) throw new AssertionError("expected " + expected + " got " + got); }
}
