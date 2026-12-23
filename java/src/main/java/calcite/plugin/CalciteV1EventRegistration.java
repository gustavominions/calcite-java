package calcite.plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.ToIntFunction;

/** Detached and transactional ABI v1 event subscriptions. It does not install or run listeners. */
public final class CalciteV1EventRegistration {
    static final long PLUGIN_EVENT_BASE = 65536, U32_MAX = 0xffff_ffffL;
    private static final int EVENT_FEATURE = 10, EFFECT_BYTES = 8 * 1_048_576, EFFECT_OVERHEAD = 256;
    private static final int BAD_ARGUMENT=-1, DENIED = -10, NOT_FOUND = -9, CONFLICT = -12, BUDGET_EXCEEDED = -15;
    private CalciteV1EventRegistration() {}

    public record Binding(long nextSubscription, Map<Long, String> liveCustomEventOwners,CalciteV1ConfigurationChannels configChannels) {
        public Binding(long nextSubscription,Map<Long,String> owners){this(nextSubscription,owners,null);}
        public Binding {
            if (nextSubscription < 0 || nextSubscription > U32_MAX) throw new IllegalArgumentException("subscription counter");
            liveCustomEventOwners = Map.copyOf(liveCustomEventOwners);
            for (long id : liveCustomEventOwners.keySet())
                if (id < PLUGIN_EVENT_BASE || id > U32_MAX) throw new IllegalArgumentException("custom event ID");
        }
    }

    public record Plan(String plugin, Map<Long, Integer> eventMasks, long nextSubscription,Map<String,Integer> channels) {
        public Plan(String plugin,Map<Long,Integer> events,long next){this(plugin,events,next,Map.of());}
        public Plan(String plugin,Map<Long,Integer> events,long next,List<String> configChannels){
            this(plugin,events,next,configurationOnly(configChannels));
        }
        private static Map<String,Integer> configurationOnly(List<String> names){
            var map=new java.util.LinkedHashMap<String,Integer>();
            for(var name:names)map.put(name,8);
            return map;
        }
        public List<String> configChannels(){return channels.entrySet().stream().filter(e->(e.getValue()&8)!=0).map(Map.Entry::getKey).toList();}
        public Plan {
            Objects.requireNonNull(plugin);
            eventMasks = Map.copyOf(eventMasks);
            channels=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(channels));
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

    /**
     * Builds a detached snapshot from committed subscriptions and the authoritative enabled set.
     * Rebuild it when either changes. This is an activity hint, not permission to run callbacks.
     */
    public static ActiveBuiltIns activeBuiltIns(List<Plan> loadOrder, Set<String> enabledPlugins) {
        var order = checkedOrder(loadOrder);
        var enabled = Set.copyOf(enabledPlugins);
        var activeOrder = new ArrayList<Plan>();
        var bits = new HookBits();
        for (var plan : order) {
            if (!enabled.contains(plan.plugin())) continue;
            activeOrder.add(plan);
            for (long event : plan.eventMasks().keySet())
                if (event < PLUGIN_EVENT_BASE && CalciteV1EventMapping.byId((int)event).isPresent()) bits.add(event);
        }
        return new ActiveBuiltIns(bits, List.copyOf(activeOrder));
    }

    public static final class ActiveBuiltIns {
        private final HookBits bits;
        private final List<Plan> activeOrder;

        private ActiveBuiltIns(HookBits bits, List<Plan> activeOrder) {
            this.bits = bits;
            this.activeOrder = activeOrder;
        }

        public boolean contains(long event) { return bits.contains(event); }
        public boolean isEmpty() { return bits.isEmpty(); }

        /** A miss skips route construction. A hit keeps original priority and plugin load order. */
        public List<Route> routes(int event) {
            return contains(event) ? orderedRoutes(event, activeOrder) : List.of();
        }
    }

    /** Package-local bit storage mirrors upstream ActiveHooks independently of event definitions. */
    static final class HookBits {
        private final long[] words = new long[4]; // 256 built-in ID slots, not plugin-defined IDs.

        boolean add(long event) {
            if (event < 0 || event >= (long) words.length * Long.SIZE) return false;
            words[(int) (event >>> 6)] |= 1L << (event & 63);
            return true;
        }

        boolean contains(long event) {
            return event >= 0 && event < (long) words.length * Long.SIZE
                    && (words[(int) (event >>> 6)] & (1L << (event & 63))) != 0;
        }

        boolean isEmpty() {
            for (long word : words)
                if (word != 0) return false;
            return true;
        }
    }

    static List<Route> builtInRoutes(int id, List<Plan> loadOrder) {
        return orderedRoutes(id, checkedOrder(loadOrder));
    }

    private static List<Plan> checkedOrder(List<Plan> loadOrder) {
        var order = List.copyOf(loadOrder);
        var unique = new HashSet<String>();
        for (Plan plan : order)
            if (!unique.add(plan.plugin())) throw new IllegalArgumentException("duplicate plugin in load order");
        return order;
    }

    private static List<Route> orderedRoutes(int id, List<Plan> order) {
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
        return event >= 0 && (event <= Integer.MAX_VALUE && CalciteV1EventMapping.byId((int)event).isPresent()
                || event >= PLUGIN_EVENT_BASE && event <= U32_MAX);
    }

    record Subscription(int status, long raw) {}
    static final class Stage {
        private final String plugin;
        private final Map<Long, String> customOwners;
        private final CalciteV1ConfigurationChannels configChannels;
        private final java.util.LinkedHashMap<String,Integer> channelStates=new java.util.LinkedHashMap<>();
        private int configBytes,playBytes;
        private final Map<Long, Integer> eventMasks = new HashMap<>();
        private long next;
        private int budget = EFFECT_BYTES;

        Stage(String plugin, Binding binding) {
            this.plugin = Objects.requireNonNull(plugin);
            this.customOwners = binding.liveCustomEventOwners();
            this.next = binding.nextSubscription();
            this.configChannels=binding.configChannels();
            if(configChannels!=null){configBytes=configChannels.payloadBytes(3);playBytes=configChannels.payloadBytes(4);}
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

        int registerChannel(String value,int bytes,int states){
            if(configChannels==null)return CalciteV1.UNSUPPORTED;
            if(bytes>budget-EFFECT_OVERHEAD)return BUDGET_EXCEEDED;
            budget-=EFFECT_OVERHEAD+bytes;
            String name;
            try{name=calcite.wire.ConfigurationPackets.id(value);}
            catch(calcite.wire.ProtocolException invalid){return BAD_ARGUMENT;}
            if(states==0||(states&~28)!=0)return BAD_ARGUMENT;
            if(CalciteV1ConfigurationChannels.RESERVED.contains(name))return CONFLICT;
            if((states&4)!=0)return CalciteV1.UNSUPPORTED;
            if(configChannels.find(name)!=null)return CONFLICT;
            if(channelStates.containsKey(name))return channelStates.get(name)==states?CalciteV1.OK:CONFLICT;
            int cfg=(states&8)==0?0:name.length()+(configBytes==0?0:1);
            int play=(states&16)==0?0:name.length()+(playBytes==0?0:1);
            if(cfg>1048576-configBytes||play>1048576-playBytes)return BUDGET_EXCEEDED;
            configBytes+=cfg;playBytes+=play;channelStates.put(name,states);
            return CalciteV1.OK;
        }
        Plan plan() { return new Plan(plugin,eventMasks,next,channelStates); }
        private static Subscription error(int status) { return new Subscription(status, 0); }
    }
}
