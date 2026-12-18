package calcite.plugin;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import calcite.plugin.CalciteV1EventRegistration.HookBits;
import calcite.plugin.CalciteV1EventRegistration.Plan;
import calcite.plugin.CalciteV1EventRegistration.Route;
import static calcite.plugin.CalciteV1EventRegistration.activeBuiltIns;
import static calcite.plugin.CalciteV1JoinQuit.Priority.EARLY;
import static calcite.plugin.CalciteV1JoinQuit.Priority.NORMAL;

public final class CalciteV1ActiveHooksTest {
    private static final long JOIN = 3, QUIT = 4, BREAK = 14, TICK = 39, CUSTOM = 65536;

    public static void main(String[] args) {
        bitVectors();
        activity();
    }

    private static void bitVectors() {
        var hooks = new HookBits();
        equal(true, hooks.isEmpty());
        System.out.println("empty=" + yes(hooks.isEmpty()) + " width=256");
        for (long event : new long[]{0, 1, 63, 64, 65, 127, 128, 129, 191, 192, 254, 255, 255, 256, 65536, 0xffff_ffffL}) {
            boolean added = hooks.add(event);
            boolean present = hooks.contains(event);
            equal(event < 256, added);
            equal(added, present);
            System.out.printf("bit %d add=%d has=%d%n", event, yes(added), yes(present));
        }
        for (long event : new long[]{2, 62, 66, 126, 130, 190, 193, 253}) {
            equal(false, hooks.contains(event));
            System.out.printf("not set %d has=%d%n", event, yes(hooks.contains(event)));
        }
        equal(false, hooks.add(-1));
        equal(false, hooks.contains(-1));
        equal(false, hooks.add(Long.MAX_VALUE));
        equal(false, hooks.isEmpty());
        System.out.println("after empty=" + yes(hooks.isEmpty()));
    }

    private static void activity() {
        var disabled = new Plan("disabled", Map.of(JOIN, 1, QUIT, 8, BREAK, 2), 3);
        var a = new Plan("a", Map.of(JOIN, 3, TICK, 2, CUSTOM, 8), 4);
        var b = new Plan("b", Map.of(JOIN, 1), 1);
        var c = new Plan("c", Map.of(BREAK, 1), 1);
        var order = List.of(disabled, a, b, c);
        var enabled = new HashSet<>(Set.of("a", "b", "c", "no-subscriptions"));
        var initial = activeBuiltIns(order, enabled);
        for (long event : new long[]{JOIN, QUIT, BREAK, TICK, CalciteV1Catalog.EVENTS.size(), CUSTOM}) {
            boolean actual = initial.contains(event);
            equal(event == JOIN || event == BREAK || event == TICK, actual);
            System.out.printf("initial %d active=%d%n", event, yes(actual));
        }
        equal(List.of(new Route("a", EARLY, (1L << 32) | JOIN), new Route("b", EARLY, JOIN),
                new Route("a", NORMAL, (2L << 32) | JOIN)), initial.routes((int) JOIN));
        equal(List.of(new Route("c", EARLY, BREAK)), initial.routes((int) BREAK));
        equal(List.of(), initial.routes((int) QUIT));
        equal(List.of(), initial.routes((int) CUSTOM));

        enabled.remove("a");
        enabled.remove("b");
        var after = activeBuiltIns(order, enabled);
        for (long event : new long[]{JOIN, QUIT, BREAK, TICK}) {
            boolean actual = after.contains(event);
            equal(event == BREAK, actual);
            System.out.printf("disabled %d active=%d%n", event, yes(actual));
        }
        equal(true, initial.contains(JOIN)); // rebuilding cannot mutate an earlier snapshot
        equal(false, initial.isEmpty());
        equal(true, activeBuiltIns(order, Set.of()).isEmpty());
        equal(true, activeBuiltIns(List.of(new Plan("custom", Map.of(CUSTOM, 1), 1)), Set.of("custom")).isEmpty());
        try {
            activeBuiltIns(List.of(a, b, a), Set.of("b"));
            throw new AssertionError("duplicate authoritative plans should be refused");
        } catch (IllegalArgumentException expected) { /* entire committed order is checked */ }
    }

    private static int yes(boolean value) { return value ? 1 : 0; }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
