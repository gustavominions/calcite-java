package calcite.plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

/** Detached and transactional ABI v1 event subscriptions. It does not install or run listeners. */
public final class CalciteV1EventRegistration {
    static final long PLUGIN_EVENT_BASE = 65536, U32_MAX = 0xffff_ffffL;
    private static final int EVENT_FEATURE = 10, EFFECT_BYTES = 8 * 1_048_576, EFFECT_OVERHEAD = 256;
    private static final int DENIED = -10, NOT_FOUND = -9, CONFLICT = -12, BUDGET_EXCEEDED = -15;
    private CalciteV1EventRegistration() {}

    public record Binding(long nextSubscription, Map<Long, String> liveCustomEventOwners) {
        public Binding {
            if (nextSubscription < 0 || nextSubscription > U32_MAX) throw new IllegalArgumentException("subscription counter");
            liveCustomEventOwners = Map.copyOf(liveCustomEventOwners);
            for (long id : liveCustomEventOwners.keySet())
                if (id < PLUGIN_EVENT_BASE || id > U32_MAX) throw new IllegalArgumentException("custom event ID");
        }
    }

    public record Plan(String plugin, Map<Long, Integer> eventMasks, long nextSubscription) {
        public Plan {
            Objects.requireNonNull(plugin);
            eventMasks = Map.copyOf(eventMasks);
            if (nextSubscription < 0 || nextSubscription > U32_MAX) throw new IllegalArgumentException("subscription counter");
            for (var item : eventMasks.entrySet())
                if (!validEvent(item.getKey()) || item.getValue() == 0 || (item.getValue() & ~0xf) != 0)
                    throw new IllegalArgumentException("invalid committed subscription mask");
        }
    }

    public record Result(int status, Optional<Plan> plan) {}
    public record Route(String plugin, CalciteV1JoinQuit.Priority priority, long target) {}

    /** Only a host-created, explicitly lent GLOBAL load turn can produce a plan. */
    public static Result lend(CalciteV1.Invocation invocation, String plugin, Binding binding,
                              ToIntFunction<CalciteV1Core> trustedLoadCallback) {
        Objects.requireNonNull(trustedLoadCallback);
        var token = invocation.token();
        if (!token.inLoad() || token.scope() != CalciteV1.Scope.GLOBAL.code())
            throw new IllegalArgumentException("not a GLOBAL load invocation");
        var stage = new Stage(plugin, Objects.requireNonNull(binding));
        try (var core = new CalciteV1Core(invocation, plugin, new byte[0], new byte[0], null, null, null,
                null, null, false, null, stage)) {
            int status = trustedLoadCallback.applyAsInt(core);
            return new Result(status, status < 0 ? Optional.empty() : Optional.of(stage.plan()));
        }
    }

    /** Pure ordering of already committed plans in authoritative plugin load order. */
    public static List<Route> joinQuitRoutes(CalciteV1JoinQuit.Event event, List<Plan> loadOrder) {
        return builtInRoutes(Objects.requireNonNull(event).id, loadOrder);
    }

    static List<Route> builtInRoutes(int id, List<Plan> loadOrder) {
        var order = List.copyOf(loadOrder);
        var unique = new HashSet<String>();
        for (Plan plan : order)
            if (!unique.add(plan.plugin())) throw new IllegalArgumentException("duplicate plugin in load order");
        var result = new ArrayList<Route>();
        for (var priority : CalciteV1JoinQuit.Priority.values()) {
            int bit = 1 << priority.wire;
            for (Plan plan : order) {
                int mask = plan.eventMasks().getOrDefault((long) id, 0);
                if ((mask & bit) != 0)
                    result.add(new Route(plan.plugin(), priority, target(id, priority, mask)));
            }
        }
        return List.copyOf(result);
    }

    static long target(int event, CalciteV1JoinQuit.Priority priority, int subscriptions) {
        int bit = 1 << priority.wire;
        if ((subscriptions & ~0xf) != 0 || (subscriptions & bit) == 0)
            throw new IllegalArgumentException("invalid priority or subscription mask");
        return subscriptions == bit ? event : ((long) (priority.wire + 1) << 32) | event;
    }

    static boolean validEvent(long event) {
        return event >= 0 && (event < CalciteV1Catalog.EVENTS.size() || (event >= PLUGIN_EVENT_BASE && event <= U32_MAX));
    }

    record Subscription(int status, long raw) {}
    static final class Stage {
        private final String plugin;
        private final Map<Long, String> customOwners;
        private final Map<Long, Integer> eventMasks = new HashMap<>();
        private long next;
        private int budget = EFFECT_BYTES;

        Stage(String plugin, Binding binding) {
            this.plugin = Objects.requireNonNull(plugin);
            this.customOwners = binding.liveCustomEventOwners();
            this.next = binding.nextSubscription();
        }

        Subscription subscribe(long event, int priority, long features) {
            if (event >= PLUGIN_EVENT_BASE) {
                if ((features & (1L << EVENT_FEATURE)) == 0) return error(CalciteV1.UNSUPPORTED);
                var owner = customOwners.get(event);
                if (owner == null) return error(NOT_FOUND);
                if (plugin.equals(owner)) return error(DENIED);
            }
            // Pinned built-ins all have feature bit 0, already checked by the outer ABI gate.
            if (budget < EFFECT_OVERHEAD) return error(BUDGET_EXCEEDED);
            budget -= EFFECT_OVERHEAD; // a valid duplicate request spends one effect charge too
            int bit = 1 << priority;
            int flags = eventMasks.getOrDefault(event, 0);
            if ((flags & bit) != 0) return error(CONFLICT);
            if (next == U32_MAX) return error(BUDGET_EXCEEDED); // conservative: never wrap a host sequence
            eventMasks.put(event, flags | bit);
            return new Subscription(CalciteV1.OK, CalciteV1.Handle.make(14, next++, 1).raw());
        }

        private Plan plan() { return new Plan(plugin, eventMasks, next); }
        private static Subscription error(int status) { return new Subscription(status, 0); }
    }
}
